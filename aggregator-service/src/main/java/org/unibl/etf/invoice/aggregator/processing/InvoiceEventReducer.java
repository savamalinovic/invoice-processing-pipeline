package org.unibl.etf.invoice.aggregator.processing;

import java.time.Clock;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.unibl.etf.invoice.common.aggregation.AggregatedInvoiceRecord;
import org.unibl.etf.invoice.common.messaging.InvoiceEvent;
import org.unibl.etf.invoice.common.messaging.InvoiceStatus;
import org.unibl.etf.invoice.common.messaging.RabbitMqTopology;
import org.unibl.etf.invoice.common.model.Invoice;

public class InvoiceEventReducer {
    private static final Logger LOGGER = LoggerFactory.getLogger(InvoiceEventReducer.class);
    private static final Map<InvoiceStatus, Set<InvoiceStatus>> DIRECT_TRANSITIONS = directTransitions();
    private static final Map<InvoiceStatus, Set<InvoiceStatus>> ACCEPTED_TRANSITIONS = acceptedTransitions();
    private static final Set<InvoiceStatus> TERMINAL_STATUSES = EnumSet.of(
            InvoiceStatus.APPROVED,
            InvoiceStatus.REJECTED,
            InvoiceStatus.FAILED);

    private final Clock clock;

    public InvoiceEventReducer(Clock clock) {
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    public AggregationResult reduce(AggregatedInvoiceRecord current, InvoiceEvent incoming)
            throws InvoiceAggregationException {
        ValidEvent event = validate(incoming);
        AggregatedInvoiceRecord previous = AggregatedInvoiceRecord.copyOf(current);
        String updatedAt = Instant.now(clock).toString();

        if (previous == null) {
            AggregatedInvoiceRecord created = recordFrom(event, updatedAt, 1L);
            LOGGER.debug("Aggregation transition decision invoiceId={} outcome=CREATED status={} version=1",
                    event.invoiceId(),
                    event.status());
            return new AggregationResult(AggregationOutcome.CREATED, null, created);
        }

        validateCurrentRecord(previous, event.invoiceId());
        InvoiceStatus currentStatus = previous.getStatus();
        if (!isAllowedTransition(currentStatus, event.status())) {
            logStaleTransition(previous, event, "lifecycle-regression-or-incompatible-transition");
            LOGGER.debug("Aggregation transition decision invoiceId={} fromStatus={} toStatus={} outcome=STALE",
                    event.invoiceId(),
                    currentStatus,
                    event.status());
            return new AggregationResult(AggregationOutcome.STALE, previous, previous);
        }

        if (currentStatus == event.status()) {
            return reduceSameStatus(previous, event, updatedAt);
        }

        long newVersion = previous.getVersion() + 1L;
        AggregatedInvoiceRecord updated = recordFrom(event, updatedAt, newVersion);
        LOGGER.debug("Aggregation transition decision invoiceId={} fromStatus={} toStatus={} outcome=UPDATED version={}",
                event.invoiceId(),
                currentStatus,
                event.status(),
                newVersion);
        return new AggregationResult(AggregationOutcome.UPDATED, previous, updated);
    }

    private AggregationResult reduceSameStatus(
            AggregatedInvoiceRecord previous,
            ValidEvent event,
            String updatedAt) {
        Instant previousTimestamp = Instant.parse(previous.getLastEventTimestamp());
        if (event.timestamp().isBefore(previousTimestamp)) {
            logStaleTransition(previous, event, "older-event-timestamp");
            LOGGER.debug("Aggregation same-status decision invoiceId={} status={} outcome=STALE",
                    event.invoiceId(),
                    event.status());
            return new AggregationResult(AggregationOutcome.STALE, previous, previous);
        }

        AggregatedInvoiceRecord candidate = recordFrom(event, updatedAt, previous.getVersion() + 1L);
        if (noMaterialChange(previous, candidate)) {
            LOGGER.debug("Aggregation same-status decision invoiceId={} status={} outcome=NO_CHANGE version={}",
                    event.invoiceId(),
                    event.status(),
                    previous.getVersion());
            return new AggregationResult(AggregationOutcome.NO_CHANGE, previous, previous);
        }

        if (!event.timestamp().isAfter(previousTimestamp)) {
            logStaleTransition(previous, event, "same-timestamp-material-change");
            LOGGER.debug("Aggregation same-status decision invoiceId={} status={} outcome=STALE",
                    event.invoiceId(),
                    event.status());
            return new AggregationResult(AggregationOutcome.STALE, previous, previous);
        }

        LOGGER.debug("Aggregation same-status decision invoiceId={} status={} outcome=UPDATED fromVersion={} toVersion={}",
                event.invoiceId(),
                event.status(),
                previous.getVersion(),
                candidate.getVersion());
        return new AggregationResult(AggregationOutcome.UPDATED, previous, candidate);
    }

    private static boolean noMaterialChange(AggregatedInvoiceRecord previous, AggregatedInvoiceRecord candidate) {
        return Objects.equals(previous.getInvoice(), candidate.getInvoice())
                && previous.getStatus() == candidate.getStatus()
                && Objects.equals(previous.getValidationErrors(), candidate.getValidationErrors())
                && Objects.equals(previous.getReason(), candidate.getReason())
                && previous.getRetryCount() == candidate.getRetryCount();
    }

    private static AggregatedInvoiceRecord recordFrom(ValidEvent event, String updatedAt, long version) {
        return new AggregatedInvoiceRecord(
                event.invoiceId(),
                event.invoice(),
                event.status(),
                event.validationErrors(),
                event.reason(),
                event.retryCount(),
                event.messageId(),
                event.eventTimestamp(),
                updatedAt,
                version);
    }

    private static ValidEvent validate(InvoiceEvent incoming) throws InvoiceAggregationException {
        if (incoming == null) {
            throw new InvoiceAggregationException("incoming event must not be null");
        }
        String messageId = normalizeRequired(incoming.getMessageId(), "messageId");
        String eventTimestamp = normalizeRequired(incoming.getEventTimestamp(), "eventTimestamp");
        Instant timestamp = parseTimestamp(eventTimestamp);
        InvoiceStatus status = incoming.getStatus();
        if (status == null || !DIRECT_TRANSITIONS.containsKey(status)) {
            throw new InvoiceAggregationException("incoming status is not supported");
        }
        Invoice invoice = incoming.getInvoice();
        if (invoice == null) {
            throw new InvoiceAggregationException("incoming invoice must not be null");
        }
        String invoiceId = normalizeRequired(invoice.getId(), "invoiceId");
        if (incoming.getRetryCount() < 0) {
            throw new InvoiceAggregationException("retryCount must not be negative");
        }

        Invoice copiedInvoice = AggregatedInvoiceRecord.copyInvoice(invoice);
        copiedInvoice.setId(invoiceId);
        return new ValidEvent(
                messageId,
                eventTimestamp,
                timestamp,
                status,
                copiedInvoice,
                invoiceId,
                incoming.getValidationErrors(),
                incoming.getReason(),
                incoming.getRetryCount());
    }

    private static void validateCurrentRecord(AggregatedInvoiceRecord current, String incomingInvoiceId)
            throws InvoiceAggregationException {
        String currentInvoiceId = normalizeRequired(current.getInvoiceId(), "current.invoiceId");
        if (!currentInvoiceId.equals(incomingInvoiceId)) {
            throw new InvoiceAggregationException("incoming invoice ID does not match current record", true);
        }
        if (current.getStatus() == null || !DIRECT_TRANSITIONS.containsKey(current.getStatus())) {
            throw new InvoiceAggregationException("current status is not supported", false);
        }
        if (current.getVersion() <= 0) {
            throw new InvoiceAggregationException("current version must be greater than zero", false);
        }
        parseTimestamp(normalizeRequired(current.getLastEventTimestamp(), "current.lastEventTimestamp"), false);
    }

    private static Instant parseTimestamp(String timestamp) throws InvoiceAggregationException {
        return parseTimestamp(timestamp, true);
    }

    private static Instant parseTimestamp(String timestamp, boolean invalidIncomingEvent)
            throws InvoiceAggregationException {
        try {
            return Instant.parse(timestamp);
        } catch (DateTimeParseException e) {
            throw new InvoiceAggregationException(
                    "eventTimestamp must be valid ISO-8601 instant",
                    e,
                    invalidIncomingEvent);
        }
    }

    private static boolean isAllowedTransition(InvoiceStatus current, InvoiceStatus incoming) {
        if (TERMINAL_STATUSES.contains(current) && current != incoming) {
            return false;
        }
        Set<InvoiceStatus> allowed = ACCEPTED_TRANSITIONS.get(current);
        return allowed != null && allowed.contains(incoming);
    }

    private static void logStaleTransition(
            AggregatedInvoiceRecord previous,
            ValidEvent event,
            String reason) {
        LOGGER.warn(
                "Stale or regressive aggregation event rejected invoiceId={} currentStatus={} incomingStatus={} routingKey={} reason={}",
                event.invoiceId(),
                previous.getStatus(),
                event.status(),
                routingKeyFor(event.status()),
                reason);
    }

    private static String routingKeyFor(InvoiceStatus status) {
        return switch (status) {
            case VALIDATED -> RabbitMqTopology.ROUTING_VALIDATED;
            case REJECTED -> RabbitMqTopology.ROUTING_REJECTED;
            case ENRICHED -> RabbitMqTopology.ROUTING_ENRICHED;
            case RETRY -> RabbitMqTopology.ROUTING_RETRY;
            case FAILED -> RabbitMqTopology.ROUTING_FAILED;
            case PENDING_APPROVAL -> RabbitMqTopology.ROUTING_PENDING_APPROVAL;
            case APPROVED -> RabbitMqTopology.ROUTING_APPROVED;
        };
    }

    private static String normalizeRequired(String value, String name) throws InvoiceAggregationException {
        if (value == null) {
            throw new InvoiceAggregationException(name + " must not be null");
        }
        String normalized = value.trim();
        if (normalized.isBlank()) {
            throw new InvoiceAggregationException(name + " must not be blank");
        }
        return normalized;
    }

    private static Map<InvoiceStatus, Set<InvoiceStatus>> directTransitions() {
        Map<InvoiceStatus, Set<InvoiceStatus>> transitions = new EnumMap<>(InvoiceStatus.class);
        transitions.put(InvoiceStatus.VALIDATED, EnumSet.of(
                InvoiceStatus.VALIDATED,
                InvoiceStatus.RETRY,
                InvoiceStatus.ENRICHED));
        transitions.put(InvoiceStatus.RETRY, EnumSet.of(
                InvoiceStatus.RETRY,
                InvoiceStatus.ENRICHED,
                InvoiceStatus.FAILED));
        transitions.put(InvoiceStatus.ENRICHED, EnumSet.of(
                InvoiceStatus.ENRICHED,
                InvoiceStatus.PENDING_APPROVAL,
                InvoiceStatus.APPROVED));
        transitions.put(InvoiceStatus.PENDING_APPROVAL, EnumSet.of(
                InvoiceStatus.PENDING_APPROVAL,
                InvoiceStatus.APPROVED,
                InvoiceStatus.REJECTED));
        transitions.put(InvoiceStatus.APPROVED, EnumSet.of(InvoiceStatus.APPROVED));
        transitions.put(InvoiceStatus.REJECTED, EnumSet.of(InvoiceStatus.REJECTED));
        transitions.put(InvoiceStatus.FAILED, EnumSet.of(InvoiceStatus.FAILED));
        return Map.copyOf(transitions);
    }

    private static Map<InvoiceStatus, Set<InvoiceStatus>> acceptedTransitions() {
        Map<InvoiceStatus, Set<InvoiceStatus>> transitions = new EnumMap<>(InvoiceStatus.class);
        for (InvoiceStatus status : DIRECT_TRANSITIONS.keySet()) {
            EnumSet<InvoiceStatus> reachable = EnumSet.noneOf(InvoiceStatus.class);
            collectReachable(status, reachable);
            transitions.put(status, Set.copyOf(reachable));
        }
        return Map.copyOf(transitions);
    }

    private static void collectReachable(InvoiceStatus status, EnumSet<InvoiceStatus> reachable) {
        if (!reachable.add(status)) {
            return;
        }
        for (InvoiceStatus next : DIRECT_TRANSITIONS.getOrDefault(status, Set.of())) {
            collectReachable(next, reachable);
        }
    }

    private record ValidEvent(
            String messageId,
            String eventTimestamp,
            Instant timestamp,
            InvoiceStatus status,
            Invoice invoice,
            String invoiceId,
            java.util.List<String> validationErrors,
            String reason,
            int retryCount) {
    }
}
