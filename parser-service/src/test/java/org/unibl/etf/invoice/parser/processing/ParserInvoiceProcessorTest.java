package org.unibl.etf.invoice.parser.processing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;

import org.unibl.etf.invoice.common.messaging.InvoiceEvent;
import org.unibl.etf.invoice.common.messaging.InvoiceStatus;
import org.unibl.etf.invoice.common.messaging.RabbitMqTopology;
import org.unibl.etf.invoice.common.model.Client;
import org.unibl.etf.invoice.common.model.Invoice;
import org.unibl.etf.invoice.common.model.InvoiceItem;
import org.unibl.etf.invoice.common.model.RateSource;
import org.unibl.etf.invoice.common.model.ValidationResult;
import org.unibl.etf.invoice.common.security.Sha256Utils;
import org.unibl.etf.invoice.common.tcp.InvoiceAckStatus;
import org.unibl.etf.invoice.common.tcp.InvoiceAcknowledgment;
import org.unibl.etf.invoice.common.tcp.InvoiceTransferFrame;
import org.unibl.etf.invoice.parser.messaging.InvoiceEventPublisher;
import org.unibl.etf.invoice.parser.messaging.InvoicePublishingException;
import org.unibl.etf.invoice.parser.redis.InvoiceDeduplicationException;
import org.unibl.etf.invoice.parser.redis.InvoiceDeduplicationStore;
import org.unibl.etf.invoice.parser.rmi.ValidatorClientException;
import org.unibl.etf.invoice.parser.tcp.InvoiceHandlingException;
import org.unibl.etf.invoice.parser.validation.InvoiceValidationClient;
import org.unibl.etf.invoice.parser.xml.InvoiceXmlParser;
import org.unibl.etf.invoice.parser.xml.InvoiceXmlParsingException;

class ParserInvoiceProcessorTest {
    private static final Clock FIXED_CLOCK = Clock.fixed(Instant.parse("2026-06-23T10:15:30Z"), ZoneOffset.UTC);
    private static final String MESSAGE_ID = "message-123";

    @Test
    void validHashContinuesProcessingAndPublishesValidatedEvent() throws Exception {
        Fixture fixture = fixture(invoice("INV-1"), validResult());

        InvoiceAcknowledgment acknowledgment = fixture.processor.handle(frame("invoice.xml"));

        assertAccepted(acknowledgment, "invoice.xml");
        assertEquals(1, fixture.deduplicationStore.tryRegisterCount);
        assertEquals(1, fixture.validationClient.callCount);
        assertEquals(1, fixture.publisher.events.size());
    }

    @Test
    void hashMismatchRejectsAndInvokesNoDownstreamDependency() throws Exception {
        Fixture fixture = fixture(invoice("INV-1"), validResult());
        byte[] xml = xml().getBytes(StandardCharsets.UTF_8);
        byte[] wrongHash = Sha256Utils.calculate("different".getBytes(StandardCharsets.UTF_8));

        InvoiceAcknowledgment acknowledgment = fixture.processor.handle(new InvoiceTransferFrame("bad.xml", xml, wrongHash));

        assertRejected(acknowledgment, "bad.xml");
        assertEquals("SHA-256 integrity check failed", acknowledgment.getMessage());
        assertNoDownstreamCalls(fixture);
    }

    @Test
    void malformedXmlRejectsAndInvokesNoRedisValidatorOrPublisher() throws Exception {
        Fixture fixture = fixture(new ThrowingXmlParser(), invoice("INV-1"), validResult());

        InvoiceAcknowledgment acknowledgment = fixture.processor.handle(frame("malformed.xml"));

        assertRejected(acknowledgment, "malformed.xml");
        assertEquals("Invoice XML could not be parsed", acknowledgment.getMessage());
        assertNoDownstreamCalls(fixture);
    }

    @Test
    void missingInvoiceIdRejectsBeforeRedis() throws Exception {
        Fixture fixture = fixture(invoice("   "), validResult());

        InvoiceAcknowledgment acknowledgment = fixture.processor.handle(frame("missing-id.xml"));

        assertRejected(acknowledgment, "missing-id.xml");
        assertEquals("Invoice ID is required", acknowledgment.getMessage());
        assertEquals(0, fixture.deduplicationStore.tryRegisterCount);
        assertEquals(0, fixture.validationClient.callCount);
        assertEquals(0, fixture.publisher.events.size());
    }

    @Test
    void surroundingInvoiceIdWhitespaceIsTrimmedAndUsedEverywhere() throws Exception {
        Invoice invoice = invoice("  INV-TRIM  ");
        Fixture fixture = fixture(invoice, validResult());

        fixture.processor.handle(frame("trim.xml"));

        assertEquals("INV-TRIM", invoice.getId());
        assertEquals(List.of("INV-TRIM"), fixture.deduplicationStore.registeredIds);
        assertEquals("INV-TRIM", fixture.publisher.events.get(0).getInvoice().getId());
    }

    @Test
    void existingDuplicateReturnsAcceptedWithoutValidatorPublisherOrRemoval() throws Exception {
        Fixture fixture = fixture(invoice("INV-DUP"), validResult());
        fixture.deduplicationStore.tryRegisterResult = false;

        InvoiceAcknowledgment acknowledgment = fixture.processor.handle(frame("duplicate.xml"));

        assertAccepted(acknowledgment, "duplicate.xml");
        assertEquals("Duplicate invoice discarded", acknowledgment.getMessage());
        assertEquals(1, fixture.deduplicationStore.tryRegisterCount);
        assertEquals(0, fixture.validationClient.callCount);
        assertEquals(0, fixture.publisher.events.size());
        assertEquals(0, fixture.deduplicationStore.removeCount);
    }

    @Test
    void validInvoicePublishesValidatedRoutingAndEventFields() throws Exception {
        Invoice invoice = invoice("INV-VALID");
        Fixture fixture = fixture(invoice, validResult());

        fixture.processor.handle(frame("valid.xml"));

        assertEquals(List.of(RabbitMqTopology.ROUTING_VALIDATED), fixture.publisher.routingKeys);
        InvoiceEvent event = fixture.publisher.events.get(0);
        assertEquals(InvoiceStatus.VALIDATED, event.getStatus());
        assertEquals(MESSAGE_ID, event.getMessageId());
        assertEquals("2026-06-23T10:15:30Z", event.getEventTimestamp());
        assertTrue(event.getValidationErrors().isEmpty());
        assertEquals(null, event.getReason());
        assertEquals(0, event.getRetryCount());
        assertSame(invoice, event.getInvoice());
        assertEquals(new BigDecimal("15.00"), event.getInvoice().getTotalBam());
        assertEquals(RateSource.API, event.getInvoice().getRateSource());
    }

    @Test
    void invalidInvoicePublishesRejectedRoutingValidationErrorsAndReason() throws Exception {
        Invoice invoice = invoice("INV-INVALID");
        ValidationResult invalid = new ValidationResult(false, List.of("first", "second"), "timestamp");
        Fixture fixture = fixture(invoice, invalid);

        InvoiceAcknowledgment acknowledgment = fixture.processor.handle(frame("invalid.xml"));

        assertAccepted(acknowledgment, "invalid.xml");
        assertEquals("Invoice rejected by validation and published", acknowledgment.getMessage());
        assertEquals(List.of(RabbitMqTopology.ROUTING_REJECTED), fixture.publisher.routingKeys);
        InvoiceEvent event = fixture.publisher.events.get(0);
        assertEquals(InvoiceStatus.REJECTED, event.getStatus());
        assertEquals(List.of("first", "second"), event.getValidationErrors());
        assertEquals("VALIDATION_FAILED", event.getReason());
        assertEquals(0, fixture.deduplicationStore.removeCount);
    }

    @Test
    void successfulValidatedPublicationReturnsAcceptedForExactFilename() throws Exception {
        Fixture fixture = fixture(invoice("INV-OK"), validResult());

        InvoiceAcknowledgment acknowledgment = fixture.processor.handle(frame("exact-name.xml"));

        assertAccepted(acknowledgment, "exact-name.xml");
        assertEquals("Invoice validated and published", acknowledgment.getMessage());
    }

    @Test
    void redisFailureReturnsRejectedAndDoesNotContinue() throws Exception {
        Fixture fixture = fixture(invoice("INV-REDIS"), validResult());
        fixture.deduplicationStore.tryRegisterException = new InvoiceDeduplicationException("redis down");

        InvoiceAcknowledgment acknowledgment = fixture.processor.handle(frame("redis.xml"));

        assertRejected(acknowledgment, "redis.xml");
        assertEquals(0, fixture.validationClient.callCount);
        assertEquals(0, fixture.publisher.events.size());
        assertEquals(0, fixture.deduplicationStore.removeCount);
    }

    @Test
    void validatorFailureAfterRegistrationRemovesKeyExactlyOnce() throws Exception {
        Fixture fixture = fixture(invoice("INV-VALIDATOR"), validResult());
        fixture.validationClient.exception = new ValidatorClientException("validator unavailable", new RuntimeException());

        InvoiceAcknowledgment acknowledgment = fixture.processor.handle(frame("validator.xml"));

        assertRejected(acknowledgment, "validator.xml");
        assertEquals(1, fixture.deduplicationStore.removeCount);
        assertEquals(List.of("INV-VALIDATOR"), fixture.deduplicationStore.removedIds);
        assertEquals(0, fixture.publisher.events.size());
    }

    @Test
    void publisherFailureAfterRegistrationRemovesKeyExactlyOnce() throws Exception {
        Fixture fixture = fixture(invoice("INV-PUBLISH"), validResult());
        fixture.publisher.exception = new InvoicePublishingException("publish failed");

        InvoiceAcknowledgment acknowledgment = fixture.processor.handle(frame("publish.xml"));

        assertRejected(acknowledgment, "publish.xml");
        assertEquals("Invoice could not be published", acknowledgment.getMessage());
        assertEquals(1, fixture.deduplicationStore.removeCount);
        assertEquals(List.of("INV-PUBLISH"), fixture.deduplicationStore.removedIds);
    }

    @Test
    void cleanupFailureStillProducesRejected() throws Exception {
        Fixture fixture = fixture(invoice("INV-CLEANUP"), validResult());
        fixture.publisher.exception = new InvoicePublishingException("publish failed");
        fixture.deduplicationStore.removeException = new InvoiceDeduplicationException("cleanup failed");

        InvoiceAcknowledgment acknowledgment = fixture.processor.handle(frame("cleanup.xml"));

        assertRejected(acknowledgment, "cleanup.xml");
        assertEquals(1, fixture.deduplicationStore.removeCount);
    }

    @Test
    void acceptedIsNotReturnedBeforePublisherCompletes() throws Exception {
        Fixture fixture = fixture(invoice("INV-BLOCK"), validResult());
        fixture.publisher.block = true;
        java.util.concurrent.ExecutorService executor = java.util.concurrent.Executors.newSingleThreadExecutor();
        try {
            Future<InvoiceAcknowledgment> future = executor.submit(() -> fixture.processor.handle(frame("block.xml")));
            assertTrue(fixture.publisher.entered.await(1, TimeUnit.SECONDS));
            assertFalse(future.isDone());
            fixture.publisher.release.countDown();
            assertAccepted(future.get(1, TimeUnit.SECONDS), "block.xml");
        } finally {
            fixture.publisher.release.countDown();
            executor.shutdownNow();
            assertTrue(executor.awaitTermination(1, TimeUnit.SECONDS));
        }
    }

    @Test
    void nullFrameThrowsInvoiceHandlingException() {
        Fixture fixture = fixture(invoice("INV-NULL"), validResult());

        assertThrows(InvoiceHandlingException.class, () -> fixture.processor.handle(null));
    }

    @Test
    void nullValidationResultIsRejectedAndCleanedUp() throws Exception {
        Fixture fixture = fixture(invoice("INV-NULL-RESULT"), null);

        InvoiceAcknowledgment acknowledgment = fixture.processor.handle(frame("null-result.xml"));

        assertRejected(acknowledgment, "null-result.xml");
        assertEquals(1, fixture.deduplicationStore.removeCount);
    }

    @Test
    void blankGeneratedMessageIdIsRejectedAndCleanedUp() throws Exception {
        Fixture fixture = fixture(invoice("INV-BLANK-MSG"), validResult(), () -> "   ");

        InvoiceAcknowledgment acknowledgment = fixture.processor.handle(frame("blank-message.xml"));

        assertRejected(acknowledgment, "blank-message.xml");
        assertEquals(1, fixture.deduplicationStore.removeCount);
        assertEquals(0, fixture.publisher.events.size());
    }

    @Test
    void unexpectedRuntimeFailureDoesNotReturnAccepted() throws Exception {
        Fixture fixture = fixture(new RuntimeXmlParser(), invoice("INV-RUNTIME"), validResult());

        InvoiceAcknowledgment acknowledgment = fixture.processor.handle(frame("runtime.xml"));

        assertRejected(acknowledgment, "runtime.xml");
        assertEquals(0, fixture.deduplicationStore.removeCount);
    }

    private static void assertAccepted(InvoiceAcknowledgment acknowledgment, String filename) {
        assertEquals(InvoiceAckStatus.ACCEPTED, acknowledgment.getStatus());
        assertEquals(filename, acknowledgment.getFilename());
    }

    private static void assertRejected(InvoiceAcknowledgment acknowledgment, String filename) {
        assertEquals(InvoiceAckStatus.REJECTED, acknowledgment.getStatus());
        assertEquals(filename, acknowledgment.getFilename());
    }

    private static void assertNoDownstreamCalls(Fixture fixture) {
        assertEquals(0, fixture.deduplicationStore.tryRegisterCount);
        assertEquals(0, fixture.validationClient.callCount);
        assertEquals(0, fixture.publisher.events.size());
    }

    private static InvoiceTransferFrame frame(String filename) {
        byte[] xml = xml().getBytes(StandardCharsets.UTF_8);
        return new InvoiceTransferFrame(filename, xml, Sha256Utils.calculate(xml));
    }

    private static String xml() {
        return """
                <invoice>
                  <id>INV-XML</id>
                  <client><name>Client</name><jib>123</jib><email>client@example.com</email></client>
                  <date>2026-06-23</date>
                  <currency>BAM</currency>
                  <items><item><description>Item</description><quantity>1</quantity><unitPrice>10.00</unitPrice></item></items>
                </invoice>
                """;
    }

    private static Invoice invoice(String id) {
        return new Invoice(
                id,
                new Client("Client", "123", "client@example.com"),
                LocalDate.of(2026, 6, 23),
                "BAM",
                List.of(new InvoiceItem("Item", BigDecimal.ONE, BigDecimal.TEN)),
                new BigDecimal("15.00"),
                RateSource.API);
    }

    private static ValidationResult validResult() {
        return new ValidationResult(true, List.of(), "2026-06-23T10:00:00Z");
    }

    private static Fixture fixture(Invoice invoice, ValidationResult validationResult) {
        return fixture(invoice, validationResult, () -> MESSAGE_ID);
    }

    private static Fixture fixture(Invoice invoice, ValidationResult validationResult, Supplier<String> messageIdSupplier) {
        return fixture(new FixedXmlParser(invoice), invoice, validationResult, messageIdSupplier);
    }

    private static Fixture fixture(InvoiceXmlParser parser, Invoice invoice, ValidationResult validationResult) {
        return fixture(parser, invoice, validationResult, () -> MESSAGE_ID);
    }

    private static Fixture fixture(
            InvoiceXmlParser parser,
            Invoice invoice,
            ValidationResult validationResult,
            Supplier<String> messageIdSupplier) {
        FakeDeduplicationStore deduplicationStore = new FakeDeduplicationStore();
        FakeValidationClient validationClient = new FakeValidationClient(validationResult);
        FakePublisher publisher = new FakePublisher();
        ParserInvoiceProcessor processor = new ParserInvoiceProcessor(
                parser,
                deduplicationStore,
                validationClient,
                publisher,
                FIXED_CLOCK,
                messageIdSupplier);
        return new Fixture(processor, deduplicationStore, validationClient, publisher, invoice);
    }

    private record Fixture(
            ParserInvoiceProcessor processor,
            FakeDeduplicationStore deduplicationStore,
            FakeValidationClient validationClient,
            FakePublisher publisher,
            Invoice invoice) {
    }

    private static final class FixedXmlParser extends InvoiceXmlParser {
        private final Invoice invoice;

        private FixedXmlParser(Invoice invoice) {
            this.invoice = invoice;
        }

        @Override
        public Invoice parse(byte[] xmlBytes) {
            return invoice;
        }
    }

    private static final class ThrowingXmlParser extends InvoiceXmlParser {
        @Override
        public Invoice parse(byte[] xmlBytes) throws InvoiceXmlParsingException {
            throw new InvoiceXmlParsingException("bad XML");
        }
    }

    private static final class RuntimeXmlParser extends InvoiceXmlParser {
        @Override
        public Invoice parse(byte[] xmlBytes) {
            throw new IllegalStateException("boom");
        }
    }

    private static final class FakeDeduplicationStore implements InvoiceDeduplicationStore {
        private boolean tryRegisterResult = true;
        private InvoiceDeduplicationException tryRegisterException;
        private InvoiceDeduplicationException removeException;
        private int tryRegisterCount;
        private int removeCount;
        private final List<String> registeredIds = new ArrayList<>();
        private final List<String> removedIds = new ArrayList<>();

        @Override
        public boolean tryRegister(String invoiceId) throws InvoiceDeduplicationException {
            tryRegisterCount++;
            registeredIds.add(invoiceId);
            if (tryRegisterException != null) {
                throw tryRegisterException;
            }
            return tryRegisterResult;
        }

        @Override
        public void remove(String invoiceId) throws InvoiceDeduplicationException {
            removeCount++;
            removedIds.add(invoiceId);
            if (removeException != null) {
                throw removeException;
            }
        }

        @Override
        public void close() {
        }
    }

    private static final class FakeValidationClient implements InvoiceValidationClient {
        private final ValidationResult result;
        private ValidatorClientException exception;
        private int callCount;
        private Invoice invoice;

        private FakeValidationClient(ValidationResult result) {
            this.result = result;
        }

        @Override
        public ValidationResult validate(Invoice invoice) throws ValidatorClientException {
            callCount++;
            this.invoice = invoice;
            if (exception != null) {
                throw exception;
            }
            return result;
        }
    }

    private static final class FakePublisher implements InvoiceEventPublisher {
        private final List<String> routingKeys = new ArrayList<>();
        private final List<InvoiceEvent> events = new ArrayList<>();
        private InvoicePublishingException exception;
        private boolean block;
        private final CountDownLatch entered = new CountDownLatch(1);
        private final CountDownLatch release = new CountDownLatch(1);

        @Override
        public void start() {
        }

        @Override
        public void publish(String routingKey, InvoiceEvent event) throws InvoicePublishingException {
            entered.countDown();
            if (block) {
                try {
                    assertTrue(release.await(1, TimeUnit.SECONDS));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new InvoicePublishingException("interrupted", e);
                }
            }
            if (exception != null) {
                throw exception;
            }
            routingKeys.add(routingKey);
            events.add(event);
        }

        @Override
        public void close() {
        }
    }
}
