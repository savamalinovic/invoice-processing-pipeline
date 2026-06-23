package org.unibl.etf.invoice.aggregator.processing;

import java.util.Objects;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.unibl.etf.invoice.aggregator.notification.ApprovedInvoiceNotificationFactory;
import org.unibl.etf.invoice.aggregator.notification.InvoiceNotificationException;
import org.unibl.etf.invoice.aggregator.notification.InvoiceNotificationSender;
import org.unibl.etf.invoice.common.aggregation.AggregatedInvoiceRecord;
import org.unibl.etf.invoice.common.messaging.InvoiceEvent;
import org.unibl.etf.invoice.common.messaging.InvoiceStatus;
import org.unibl.etf.invoice.common.notification.ApprovedInvoiceNotification;

public final class NotifyingAggregatorEventProcessor implements AggregatorEventProcessor {
    private static final Logger LOGGER = LoggerFactory.getLogger(NotifyingAggregatorEventProcessor.class);

    private final AggregatorEventProcessor delegate;
    private final ApprovedInvoiceNotificationFactory notificationFactory;
    private final InvoiceNotificationSender notificationSender;

    public NotifyingAggregatorEventProcessor(
            AggregatorEventProcessor delegate,
            ApprovedInvoiceNotificationFactory notificationFactory,
            InvoiceNotificationSender notificationSender) {
        this.delegate = Objects.requireNonNull(delegate, "delegate must not be null");
        this.notificationFactory = Objects.requireNonNull(notificationFactory, "notificationFactory must not be null");
        this.notificationSender = Objects.requireNonNull(notificationSender, "notificationSender must not be null");
    }

    @Override
    public AggregationResult process(InvoiceEvent event) throws AggregatorEventProcessingException {
        AggregationResult result = delegate.process(event);
        if (!shouldNotify(result)) {
            if (result.getOutcome() == AggregationOutcome.DUPLICATE
                    || result.getOutcome() == AggregationOutcome.STALE
                    || result.getOutcome() == AggregationOutcome.NO_CHANGE) {
                LOGGER.warn("Approved event not notified outcome={}", result.getOutcome());
            }
            LOGGER.debug("Approved notification decision outcome={} notify=false", result.getOutcome());
            return result;
        }

        AggregatedInvoiceRecord current = result.getCurrentRecord();
        try {
            ApprovedInvoiceNotification notification = notificationFactory.create(current);
            notificationSender.send(notification);
        } catch (InvoiceNotificationException e) {
            LOGGER.error("Approved invoice notification failed invoiceId={}", invoiceId(current), e);
        }
        return result;
    }

    private static boolean shouldNotify(AggregationResult result) {
        AggregatedInvoiceRecord current = result.getCurrentRecord();
        if (current == null || current.getStatus() != InvoiceStatus.APPROVED) {
            return false;
        }
        return switch (result.getOutcome()) {
            case CREATED -> true;
            case UPDATED -> {
                AggregatedInvoiceRecord previous = result.getPreviousRecord();
                yield previous == null || previous.getStatus() != InvoiceStatus.APPROVED;
            }
            case DUPLICATE, STALE, NO_CHANGE -> false;
        };
    }

    private static String invoiceId(AggregatedInvoiceRecord record) {
        return record == null ? null : record.getInvoiceId();
    }
}
