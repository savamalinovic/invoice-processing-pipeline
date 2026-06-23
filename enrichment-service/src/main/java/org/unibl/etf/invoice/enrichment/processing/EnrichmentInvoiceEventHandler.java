package org.unibl.etf.invoice.enrichment.processing;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Locale;
import java.util.Objects;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.unibl.etf.invoice.common.messaging.InvoiceEvent;
import org.unibl.etf.invoice.common.messaging.InvoiceStatus;
import org.unibl.etf.invoice.common.messaging.RabbitMqTopology;
import org.unibl.etf.invoice.common.model.Invoice;
import org.unibl.etf.invoice.enrichment.messaging.EnrichmentEventPublisher;
import org.unibl.etf.invoice.enrichment.messaging.InvoiceEventHandler;
import org.unibl.etf.invoice.enrichment.messaging.InvoiceEventHandlingException;
import org.unibl.etf.invoice.enrichment.messaging.InvoiceEventPublishingException;
import org.unibl.etf.invoice.enrichment.rate.ExchangeRateException;
import org.unibl.etf.invoice.enrichment.rate.ExchangeRateProvider;
import org.unibl.etf.invoice.enrichment.rate.ExchangeRateQuote;

public class EnrichmentInvoiceEventHandler implements InvoiceEventHandler {
    private static final Logger LOGGER = LoggerFactory.getLogger(EnrichmentInvoiceEventHandler.class);

    private final ExchangeRateProvider rateProvider;
    private final InvoiceAmountCalculator amountCalculator;
    private final EnrichmentEventFactory eventFactory;
    private final EnrichmentEventPublisher publisher;
    private final int maxRetryCount;
    private final int totalBamScale;

    public EnrichmentInvoiceEventHandler(
            ExchangeRateProvider rateProvider,
            InvoiceAmountCalculator amountCalculator,
            EnrichmentEventFactory eventFactory,
            EnrichmentEventPublisher publisher,
            int maxRetryCount,
            int totalBamScale) {
        this.rateProvider = Objects.requireNonNull(rateProvider, "rateProvider must not be null");
        this.amountCalculator = Objects.requireNonNull(amountCalculator, "amountCalculator must not be null");
        this.eventFactory = Objects.requireNonNull(eventFactory, "eventFactory must not be null");
        this.publisher = Objects.requireNonNull(publisher, "publisher must not be null");
        this.maxRetryCount = requireRange(maxRetryCount, "maxRetryCount", 1, 100);
        this.totalBamScale = requireRange(totalBamScale, "totalBamScale", 0, 6);
    }

    @Override
    public void handle(InvoiceEvent event) throws InvoiceEventHandlingException {
        try {
            handleInternal(event);
        } catch (InvoiceEventHandlingException e) {
            throw e;
        } catch (RuntimeException e) {
            LOGGER.error("Unexpected enrichment processing failure", e);
            throw new InvoiceEventHandlingException("Unexpected enrichment processing failure", e, true);
        }
    }

    private void handleInternal(InvoiceEvent event) throws InvoiceEventHandlingException {
        InvoiceEvent validEvent = requireIncomingEvent(event);
        Invoice invoice = validEvent.getInvoice();
        String invoiceId = invoice.getId().trim();
        InvoiceStatus status = validEvent.getStatus();
        int retryCount = validEvent.getRetryCount();

        LOGGER.info("Enrichment processing started invoiceId={} status={} retryCount={}",
                invoiceId,
                status,
                retryCount);

        if (status == InvoiceStatus.RETRY) {
            clearStaleEnrichmentFields(invoice, invoiceId);
        }

        try {
            String currency = normalizeCurrency(invoice.getCurrency());
            invoice.setCurrency(currency);
            BigDecimal originalTotal = amountCalculator.calculateOriginalTotal(invoice);
            LOGGER.info("Original invoice total calculated invoiceId={}", invoiceId);

            ExchangeRateQuote quote = rateProvider.getRateToBam(currency);
            LOGGER.info("Exchange rate obtained invoiceId={} currency={} rateSource={}",
                    invoiceId,
                    currency,
                    quote.getRateSource());

            BigDecimal totalBam = originalTotal.multiply(quote.getRateToBam())
                    .setScale(totalBamScale, RoundingMode.HALF_UP);
            if (totalBam.signum() <= 0) {
                throw new InvoiceEnrichmentException("Invoice totalBam must be greater than zero");
            }
            LOGGER.info("Invoice totalBAM calculated invoiceId={}", invoiceId);

            invoice.setTotalBam(totalBam);
            invoice.setRateSource(quote.getRateSource());
            InvoiceEvent enrichedEvent = eventFactory.createEnrichedEvent(validEvent);
            publish(RabbitMqTopology.ROUTING_ENRICHED, enrichedEvent, "ENRICHED");
        } catch (InvoiceEnrichmentException e) {
            throw permanentFailure("Permanent enrichment data failure invoiceId=" + invoiceId, e);
        } catch (ExchangeRateException e) {
            LOGGER.warn("Exchange rate unavailable invoiceId={} status={} retryCount={}",
                    invoiceId,
                    status,
                    retryCount);
            handleRateFailure(validEvent, invoiceId, retryCount);
        }
    }

    private InvoiceEvent requireIncomingEvent(InvoiceEvent event) throws InvoiceEventHandlingException {
        try {
            if (event == null) {
                throw new InvoiceEnrichmentException("Invoice event must not be null");
            }
            InvoiceStatus status = event.getStatus();
            if (status == InvoiceStatus.VALIDATED) {
                if (event.getRetryCount() != 0) {
                    throw new InvoiceEnrichmentException("VALIDATED event retryCount must be zero");
                }
            } else if (status == InvoiceStatus.RETRY) {
                if (event.getRetryCount() <= 0) {
                    throw new InvoiceEnrichmentException("RETRY event retryCount must be greater than zero");
                }
            } else {
                throw new InvoiceEnrichmentException("Unsupported enrichment input status " + status);
            }

            Invoice invoice = event.getInvoice();
            if (invoice == null) {
                throw new InvoiceEnrichmentException("Invoice event invoice must not be null");
            }
            if (invoice.getId() == null || invoice.getId().isBlank()) {
                throw new InvoiceEnrichmentException("Invoice ID must not be blank");
            }
            if (invoice.getCurrency() == null || invoice.getCurrency().isBlank()) {
                throw new InvoiceEnrichmentException("Invoice currency must not be blank");
            }
            return event;
        } catch (InvoiceEnrichmentException e) {
            throw permanentFailure("Permanent enrichment input failure", e);
        }
    }

    private void handleRateFailure(InvoiceEvent event, String invoiceId, int retryCount)
            throws InvoiceEventHandlingException {
        if (event.getStatus() == InvoiceStatus.VALIDATED) {
            InvoiceEvent retryEvent = eventFactory.createRetryEvent(event, 1);
            publish(RabbitMqTopology.ROUTING_RETRY, retryEvent, "RETRY");
            LOGGER.warn("Retry scheduled invoiceId={} retryCount={}", invoiceId, 1);
            return;
        }

        if (retryCount < maxRetryCount) {
            int nextRetryCount = retryCount + 1;
            InvoiceEvent retryEvent = eventFactory.createRetryEvent(event, nextRetryCount);
            publish(RabbitMqTopology.ROUTING_RETRY, retryEvent, "RETRY");
            LOGGER.warn("Retry scheduled invoiceId={} retryCount={}", invoiceId, nextRetryCount);
            return;
        }

        InvoiceEvent failedEvent = eventFactory.createFailedEvent(event, retryCount);
        publish(RabbitMqTopology.ROUTING_FAILED, failedEvent, "FAILED");
        LOGGER.warn("Maximum enrichment retries reached invoiceId={} retryCount={}", invoiceId, retryCount);
    }

    private void publish(String routingKey, InvoiceEvent event, String eventName) throws InvoiceEventHandlingException {
        try {
            publisher.publish(routingKey, event);
        } catch (InvoiceEventPublishingException e) {
            LOGGER.error("Enrichment publication failure invoiceId={} routingKey={}",
                    event.getInvoice().getId(),
                    routingKey,
                    e);
            throw new InvoiceEventHandlingException(
                    "Enrichment publication failed routingKey=" + routingKey,
                    e,
                    true);
        }
        LOGGER.info("{} publication confirmed invoiceId={} retryCount={}",
                eventName,
                event.getInvoice().getId(),
                event.getRetryCount());
    }

    private static String normalizeCurrency(String currency) throws InvoiceEnrichmentException {
        if (currency == null || currency.isBlank()) {
            throw new InvoiceEnrichmentException("Invoice currency must not be blank");
        }
        return currency.trim().toUpperCase(Locale.ROOT);
    }

    private static void clearStaleEnrichmentFields(Invoice invoice, String invoiceId) {
        if (invoice.getTotalBam() != null || invoice.getRateSource() != null) {
            invoice.setTotalBam(null);
            invoice.setRateSource(null);
            LOGGER.warn("Stale enrichment fields cleared from retry event invoiceId={}", invoiceId);
        }
    }

    private static InvoiceEventHandlingException permanentFailure(String message, InvoiceEnrichmentException cause) {
        LOGGER.warn("Permanently invalid enrichment event rejected reason={}", cause.getMessage());
        return new InvoiceEventHandlingException(message, cause, false);
    }

    private static int requireRange(int value, String name, int minInclusive, int maxInclusive) {
        if (value < minInclusive || value > maxInclusive) {
            throw new IllegalArgumentException(name
                    + " must be between "
                    + minInclusive
                    + " and "
                    + maxInclusive);
        }
        return value;
    }
}
