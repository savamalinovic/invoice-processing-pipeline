package org.unibl.etf.invoice.parser.processing;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.unibl.etf.invoice.common.messaging.InvoiceEvent;
import org.unibl.etf.invoice.common.messaging.InvoiceStatus;
import org.unibl.etf.invoice.common.messaging.RabbitMqTopology;
import org.unibl.etf.invoice.common.model.Invoice;
import org.unibl.etf.invoice.common.model.ValidationResult;
import org.unibl.etf.invoice.common.security.Sha256Utils;
import org.unibl.etf.invoice.common.tcp.InvoiceAcknowledgment;
import org.unibl.etf.invoice.common.tcp.InvoiceTransferFrame;
import org.unibl.etf.invoice.parser.messaging.InvoiceEventPublisher;
import org.unibl.etf.invoice.parser.messaging.InvoicePublishingException;
import org.unibl.etf.invoice.parser.redis.InvoiceDeduplicationException;
import org.unibl.etf.invoice.parser.redis.InvoiceDeduplicationStore;
import org.unibl.etf.invoice.parser.rmi.ValidatorClientException;
import org.unibl.etf.invoice.parser.tcp.InvoiceFrameHandler;
import org.unibl.etf.invoice.parser.tcp.InvoiceHandlingException;
import org.unibl.etf.invoice.parser.validation.InvoiceValidationClient;
import org.unibl.etf.invoice.parser.xml.InvoiceXmlParser;
import org.unibl.etf.invoice.parser.xml.InvoiceXmlParsingException;

public class ParserInvoiceProcessor implements InvoiceFrameHandler {
    private static final Logger LOGGER = LoggerFactory.getLogger(ParserInvoiceProcessor.class);
    private static final String VALIDATION_FAILED_REASON = "VALIDATION_FAILED";

    private final InvoiceXmlParser xmlParser;
    private final InvoiceDeduplicationStore deduplicationStore;
    private final InvoiceValidationClient validationClient;
    private final InvoiceEventPublisher eventPublisher;
    private final Clock clock;
    private final Supplier<String> messageIdSupplier;

    public ParserInvoiceProcessor(
            InvoiceXmlParser xmlParser,
            InvoiceDeduplicationStore deduplicationStore,
            InvoiceValidationClient validationClient,
            InvoiceEventPublisher eventPublisher) {
        this(
                xmlParser,
                deduplicationStore,
                validationClient,
                eventPublisher,
                Clock.systemUTC(),
                () -> UUID.randomUUID().toString());
    }

    public ParserInvoiceProcessor(
            InvoiceXmlParser xmlParser,
            InvoiceDeduplicationStore deduplicationStore,
            InvoiceValidationClient validationClient,
            InvoiceEventPublisher eventPublisher,
            Clock clock,
            Supplier<String> messageIdSupplier) {
        this.xmlParser = Objects.requireNonNull(xmlParser, "xmlParser must not be null");
        this.deduplicationStore = Objects.requireNonNull(deduplicationStore, "deduplicationStore must not be null");
        this.validationClient = Objects.requireNonNull(validationClient, "validationClient must not be null");
        this.eventPublisher = Objects.requireNonNull(eventPublisher, "eventPublisher must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.messageIdSupplier = Objects.requireNonNull(messageIdSupplier, "messageIdSupplier must not be null");
    }

    @Override
    public InvoiceAcknowledgment handle(InvoiceTransferFrame frame) throws InvoiceHandlingException {
        if (frame == null) {
            throw new InvoiceHandlingException("Invoice frame must not be null");
        }

        String filename = frame.getFilename();
        byte[] xmlContent = frame.getXmlContent();
        byte[] suppliedHash = frame.getSha256();
        String invoiceId = null;
        boolean registeredByThisInvocation = false;

        try {
            LOGGER.info("PROCESSING_STARTED filename={} xmlBytes={}", filename, length(xmlContent));

            if (!Sha256Utils.matches(xmlContent, suppliedHash)) {
                LOGGER.warn("SHA-256 integrity mismatch filename={}", filename);
                return completed(filename, InvoiceAcknowledgment.rejected(filename, "SHA-256 integrity check failed"));
            }
            LOGGER.info("INTEGRITY_VERIFIED filename={}", filename);

            Invoice invoice = parseInvoice(filename, xmlContent);
            invoiceId = canonicalInvoiceId(invoice);
            if (invoiceId == null) {
                LOGGER.warn("Missing invoice ID filename={}", filename);
                return completed(filename, InvoiceAcknowledgment.rejected(filename, "Invoice ID is required"));
            }
            invoice.setId(invoiceId);
            LOGGER.info("XML_PARSED filename={} invoiceId={}", filename, invoiceId);

            try {
                registeredByThisInvocation = deduplicationStore.tryRegister(invoiceId);
            } catch (InvoiceDeduplicationException e) {
                LOGGER.error("Redis deduplication failure filename={} invoiceId={}", filename, invoiceId, e);
                LOGGER.warn("Infrastructure failure causing REJECTED acknowledgment filename={} invoiceId={}", filename, invoiceId);
                return completed(filename, InvoiceAcknowledgment.rejected(filename, "Invoice could not be registered"));
            }

            if (!registeredByThisInvocation) {
                LOGGER.info("DUPLICATE_DETECTED filename={} invoiceId={}", filename, invoiceId);
                LOGGER.warn("Duplicate invoice discarded filename={} invoiceId={}", filename, invoiceId);
                return completed(filename, InvoiceAcknowledgment.accepted(filename, "Duplicate invoice discarded"));
            }
            LOGGER.debug("Redis registration succeeded filename={} invoiceId={}", filename, invoiceId);

            ValidationResult validationResult;
            try {
                validationResult = validationClient.validate(invoice);
            } catch (ValidatorClientException e) {
                LOGGER.error("Validator communication failure filename={} invoiceId={}", filename, invoiceId, e);
                cleanupAfterInfrastructureFailure("validator", filename, invoiceId, registeredByThisInvocation);
                LOGGER.warn("Infrastructure failure causing REJECTED acknowledgment filename={} invoiceId={}", filename, invoiceId);
                return completed(filename, InvoiceAcknowledgment.rejected(filename, "Invoice could not be validated"));
            }
            if (validationResult == null) {
                LOGGER.error("Validator returned null result filename={} invoiceId={}", filename, invoiceId);
                cleanupAfterInfrastructureFailure("validator-null-result", filename, invoiceId, registeredByThisInvocation);
                return completed(filename, InvoiceAcknowledgment.rejected(filename, "Invoice could not be validated"));
            }

            LOGGER.info("VALIDATION_COMPLETED invoiceId={} valid={} errorCount={}",
                    invoiceId,
                    validationResult.isValid(),
                    validationResult.getErrors().size());

            PublicationPlan publicationPlan = publicationPlan(invoice, validationResult);
            if (!validationResult.isValid()) {
                LOGGER.warn("Business validation rejected invoiceId={} errorCount={}",
                        invoiceId,
                        validationResult.getErrors().size());
            }
            LOGGER.debug("Event constructed invoiceId={} messageId={} routingKey={} status={} retryCount={}",
                    invoiceId,
                    publicationPlan.event().getMessageId(),
                    publicationPlan.routingKey(),
                    publicationPlan.event().getStatus(),
                    publicationPlan.event().getRetryCount());

            try {
                eventPublisher.publish(publicationPlan.routingKey(), publicationPlan.event());
            } catch (InvoicePublishingException e) {
                LOGGER.error("RabbitMQ publication failure filename={} invoiceId={} routingKey={}",
                        filename,
                        invoiceId,
                        publicationPlan.routingKey(),
                        e);
                cleanupAfterInfrastructureFailure("publisher", filename, invoiceId, registeredByThisInvocation);
                LOGGER.warn("Infrastructure failure causing REJECTED acknowledgment filename={} invoiceId={}", filename, invoiceId);
                return completed(filename, InvoiceAcknowledgment.rejected(filename, "Invoice could not be published"));
            }

            LOGGER.info("PUBLICATION_CONFIRMED invoiceId={} messageId={} routingKey={}",
                    invoiceId,
                    publicationPlan.event().getMessageId(),
                    publicationPlan.routingKey());

            if (validationResult.isValid()) {
                return completed(filename, InvoiceAcknowledgment.accepted(filename, "Invoice validated and published"));
            }
            return completed(filename,
                    InvoiceAcknowledgment.accepted(filename, "Invoice rejected by validation and published"));
        } catch (ExpectedRejectedAcknowledgment e) {
            return completed(filename, InvoiceAcknowledgment.rejected(filename, e.getMessage()));
        } catch (RuntimeException e) {
            LOGGER.error("Unexpected Parser invoice processing failure filename={} invoiceId={}", filename, invoiceId, e);
            if (invoiceId != null) {
                cleanupAfterInfrastructureFailure("unexpected", filename, invoiceId, registeredByThisInvocation);
            }
            return completed(filename, InvoiceAcknowledgment.rejected(filename, "Invoice processing failed"));
        }
    }

    private Invoice parseInvoice(String filename, byte[] xmlContent) {
        try {
            return xmlParser.parse(xmlContent);
        } catch (InvoiceXmlParsingException e) {
            LOGGER.warn("Malformed invoice XML filename={} message={}", filename, safeMessage(e.getMessage()));
            throw new ExpectedRejectedAcknowledgment("Invoice XML could not be parsed");
        }
    }

    private String canonicalInvoiceId(Invoice invoice) {
        if (invoice == null || invoice.getId() == null) {
            return null;
        }
        String trimmed = invoice.getId().trim();
        return trimmed.isBlank() ? null : trimmed;
    }

    private PublicationPlan publicationPlan(Invoice invoice, ValidationResult validationResult) {
        String messageId = messageIdSupplier.get();
        if (messageId == null || messageId.isBlank()) {
            throw new IllegalStateException("Generated message ID must not be blank");
        }

        String eventTimestamp = Instant.now(clock).toString();
        InvoiceStatus status = validationResult.isValid() ? InvoiceStatus.VALIDATED : InvoiceStatus.REJECTED;
        String routingKey = validationResult.isValid()
                ? RabbitMqTopology.ROUTING_VALIDATED
                : RabbitMqTopology.ROUTING_REJECTED;
        List<String> validationErrors = validationResult.isValid() ? List.of() : validationResult.getErrors();
        String reason = validationResult.isValid() ? null : VALIDATION_FAILED_REASON;

        return new PublicationPlan(
                routingKey,
                new InvoiceEvent(
                        messageId,
                        eventTimestamp,
                        status,
                        invoice,
                        validationErrors,
                        reason,
                        0));
    }

    private void cleanupAfterInfrastructureFailure(
            String operation,
            String filename,
            String invoiceId,
            boolean registeredByThisInvocation) {
        if (!registeredByThisInvocation) {
            return;
        }

        try {
            deduplicationStore.remove(invoiceId);
            LOGGER.debug("COMPENSATING_CLEANUP operation={} filename={} invoiceId={}", operation, filename, invoiceId);
        } catch (InvoiceDeduplicationException e) {
            LOGGER.error("Compensating Redis cleanup failure operation={} filename={} invoiceId={}",
                    operation,
                    filename,
                    invoiceId,
                    e);
        }
    }

    private InvoiceAcknowledgment completed(String filename, InvoiceAcknowledgment acknowledgment) {
        LOGGER.info("PROCESSING_COMPLETED filename={} status={}", filename, acknowledgment.getStatus());
        return acknowledgment;
    }

    private static int length(byte[] bytes) {
        return bytes == null ? 0 : bytes.length;
    }

    private static String safeMessage(String message) {
        if (message == null) {
            return "<none>";
        }
        return message.replace('\r', ' ').replace('\n', ' ').replace('\t', ' ').trim();
    }

    private record PublicationPlan(String routingKey, InvoiceEvent event) {
    }

    private static final class ExpectedRejectedAcknowledgment extends RuntimeException {
        private ExpectedRejectedAcknowledgment(String message) {
            super(message);
        }
    }
}
