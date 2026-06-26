package org.unibl.etf.invoice.aggregator.processing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertIterableEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

import org.unibl.etf.invoice.common.aggregation.AggregatedInvoiceRecord;
import org.unibl.etf.invoice.common.messaging.InvoiceEvent;
import org.unibl.etf.invoice.common.messaging.InvoiceStatus;
import org.unibl.etf.invoice.common.model.Client;
import org.unibl.etf.invoice.common.model.Invoice;
import org.unibl.etf.invoice.common.model.InvoiceItem;
import org.unibl.etf.invoice.common.model.RateSource;

class InvoiceEventReducerTest {
    private static final Clock FIXED_CLOCK = Clock.fixed(
            Instant.parse("2026-06-22T12:30:00Z"),
            ZoneOffset.UTC);
    private static final long WAIT_SECONDS = 5L;

    private final InvoiceEventReducer reducer = new InvoiceEventReducer(FIXED_CLOCK);

    @Test
    void firstEventOfEveryStatusCreatesVersionOneRecord() throws Exception {
        for (InvoiceStatus status : InvoiceStatus.values()) {
            InvoiceEvent event = event(status, "msg-" + status.name(), "2026-06-22T12:15:30Z");

            AggregationResult result = reducer.reduce(null, event);

            assertEquals(AggregationOutcome.CREATED, result.getOutcome());
            assertEquals(1L, result.getCurrentRecord().getVersion());
            assertEquals(status, result.getCurrentRecord().getStatus());
            assertEquals("2026-06-22T12:30:00Z", result.getCurrentRecord().getUpdatedAt());
        }
    }

    @Test
    void allAllowedTransitionsUpdateVersionExactlyOnce() throws Exception {
        for (Map.Entry<InvoiceStatus, Set<InvoiceStatus>> entry : allowedTransitions().entrySet()) {
            for (InvoiceStatus nextStatus : entry.getValue()) {
                AggregatedInvoiceRecord current = current(entry.getKey(), "2026-06-22T12:00:00Z", 4L);
                InvoiceEvent incoming = event(nextStatus, "msg-next", "2026-06-22T12:05:00Z");
                makeMateriallyDifferent(incoming);

                AggregationResult result = reducer.reduce(current, incoming);

                assertEquals(AggregationOutcome.UPDATED, result.getOutcome());
                assertEquals(5L, result.getCurrentRecord().getVersion());
                assertEquals(nextStatus, result.getCurrentRecord().getStatus());
                assertEquals(4L, current.getVersion());
            }
        }
    }

    @Test
    void disallowedRegressionsReturnStale() throws Exception {
        AggregatedInvoiceRecord enriched = current(InvoiceStatus.ENRICHED, "2026-06-22T12:00:00Z", 2L);

        AggregationResult result = reducer.reduce(
                enriched,
                event(InvoiceStatus.VALIDATED, "msg-regression", "2026-06-22T12:10:00Z"));

        assertEquals(AggregationOutcome.STALE, result.getOutcome());
        assertEquals(enriched, result.getCurrentRecord());
    }

    @Test
    void enrichedCannotOverwritePendingApproval() throws Exception {
        AggregatedInvoiceRecord pending = current(InvoiceStatus.PENDING_APPROVAL, "2026-06-22T12:10:00Z", 3L);

        AggregationResult result = reducer.reduce(
                pending,
                event(InvoiceStatus.ENRICHED, "msg-enriched", "2026-06-22T12:15:00Z"));

        assertEquals(AggregationOutcome.STALE, result.getOutcome());
        assertEquals(InvoiceStatus.PENDING_APPROVAL, result.getCurrentRecord().getStatus());
    }

    @Test
    void validatedCannotOverwriteEnriched() throws Exception {
        AggregatedInvoiceRecord enriched = current(InvoiceStatus.ENRICHED, "2026-06-22T12:10:00Z", 3L);

        AggregationResult result = reducer.reduce(
                enriched,
                event(InvoiceStatus.VALIDATED, "msg-validated", "2026-06-22T12:15:00Z"));

        assertEquals(AggregationOutcome.STALE, result.getOutcome());
        assertEquals(InvoiceStatus.ENRICHED, result.getCurrentRecord().getStatus());
    }

    @Test
    void nonTerminalStatusesCannotOverwriteTerminalStatuses() throws Exception {
        for (InvoiceStatus terminalStatus : List.of(
                InvoiceStatus.APPROVED,
                InvoiceStatus.REJECTED,
                InvoiceStatus.FAILED)) {
            for (InvoiceStatus attempted : List.of(
                    InvoiceStatus.VALIDATED,
                    InvoiceStatus.RETRY,
                    InvoiceStatus.ENRICHED,
                    InvoiceStatus.PENDING_APPROVAL)) {
                AggregatedInvoiceRecord terminal = current(terminalStatus, "2026-06-22T12:00:00Z", 3L);

                AggregationResult result = reducer.reduce(
                        terminal,
                        event(attempted, "msg-terminal-" + terminalStatus + "-" + attempted,
                                "2026-06-22T12:10:00Z"));

                assertEquals(AggregationOutcome.STALE, result.getOutcome());
                assertEquals(terminalStatus, result.getCurrentRecord().getStatus());
            }
        }
    }

    @Test
    void pendingApprovalCanMoveToApprovedOrRejected() throws Exception {
        AggregatedInvoiceRecord pending = current(InvoiceStatus.PENDING_APPROVAL, "2026-06-22T12:00:00Z", 7L);

        AggregationResult approved = reducer.reduce(
                pending,
                event(InvoiceStatus.APPROVED, "msg-approved", "2026-06-22T12:10:00Z"));
        AggregationResult rejected = reducer.reduce(
                pending,
                event(InvoiceStatus.REJECTED, "msg-rejected", "2026-06-22T12:10:00Z"));

        assertEquals(AggregationOutcome.UPDATED, approved.getOutcome());
        assertEquals(InvoiceStatus.APPROVED, approved.getCurrentRecord().getStatus());
        assertEquals(AggregationOutcome.UPDATED, rejected.getOutcome());
        assertEquals(InvoiceStatus.REJECTED, rejected.getCurrentRecord().getStatus());
    }

    @Test
    void reachableDownstreamTransitionsCanSkipUncommittedIntermediateStates() throws Exception {
        AggregatedInvoiceRecord validated = current(InvoiceStatus.VALIDATED, "2026-06-22T12:00:00Z", 1L);

        AggregationResult pending = reducer.reduce(
                validated,
                event(InvoiceStatus.PENDING_APPROVAL, "msg-pending", "2026-06-22T12:10:00Z"));
        AggregationResult failed = reducer.reduce(
                validated,
                event(InvoiceStatus.FAILED, "msg-failed", "2026-06-22T12:10:00Z"));

        assertEquals(AggregationOutcome.UPDATED, pending.getOutcome());
        assertEquals(InvoiceStatus.PENDING_APPROVAL, pending.getCurrentRecord().getStatus());
        assertEquals(AggregationOutcome.UPDATED, failed.getOutcome());
        assertEquals(InvoiceStatus.FAILED, failed.getCurrentRecord().getStatus());
    }

    @Test
    void concurrentEnrichedAndPendingApprovalFinalizePendingWhenPendingCompletesFirst() throws Exception {
        assertConcurrentEnrichedAndPendingApprovalFinalState(InvoiceStatus.PENDING_APPROVAL);
    }

    @Test
    void concurrentEnrichedAndPendingApprovalFinalizePendingWhenEnrichedCompletesFirst() throws Exception {
        assertConcurrentEnrichedAndPendingApprovalFinalState(InvoiceStatus.ENRICHED);
    }

    @Test
    void retryStatusSupportsRetryEnrichedAndFailed() throws Exception {
        AggregatedInvoiceRecord retry = current(InvoiceStatus.RETRY, "2026-06-22T12:00:00Z", 2L);

        InvoiceEvent retryAgain = event(InvoiceStatus.RETRY, "msg-retry", "2026-06-22T12:05:00Z");
        retryAgain.setRetryCount(2);

        assertEquals(AggregationOutcome.UPDATED, reducer.reduce(retry, retryAgain).getOutcome());
        assertEquals(AggregationOutcome.UPDATED,
                reducer.reduce(retry, event(InvoiceStatus.ENRICHED, "msg-enriched", "2026-06-22T12:05:00Z"))
                        .getOutcome());
        assertEquals(AggregationOutcome.UPDATED,
                reducer.reduce(retry, event(InvoiceStatus.FAILED, "msg-failed", "2026-06-22T12:05:00Z"))
                        .getOutcome());
    }

    @Test
    void olderSameStatusEventIsStale() throws Exception {
        AggregatedInvoiceRecord current = current(InvoiceStatus.ENRICHED, "2026-06-22T12:10:00Z", 3L);

        AggregationResult result = reducer.reduce(
                current,
                event(InvoiceStatus.ENRICHED, "msg-old", "2026-06-22T12:05:00Z"));

        assertEquals(AggregationOutcome.STALE, result.getOutcome());
        assertEquals(current, result.getCurrentRecord());
    }

    @Test
    void newerSameStatusEventWithMaterialChangeUpdates() throws Exception {
        AggregatedInvoiceRecord current = current(InvoiceStatus.ENRICHED, "2026-06-22T12:10:00Z", 3L);
        InvoiceEvent incoming = event(InvoiceStatus.ENRICHED, "msg-new", "2026-06-22T12:15:00Z");
        incoming.setReason("new reason");

        AggregationResult result = reducer.reduce(current, incoming);

        assertEquals(AggregationOutcome.UPDATED, result.getOutcome());
        assertEquals(4L, result.getCurrentRecord().getVersion());
        assertEquals("new reason", result.getCurrentRecord().getReason());
    }

    @Test
    void identicalNewerSameStatusEventProducesNoChange() throws Exception {
        AggregatedInvoiceRecord current = current(InvoiceStatus.ENRICHED, "2026-06-22T12:10:00Z", 3L);
        InvoiceEvent incoming = event(InvoiceStatus.ENRICHED, "msg-new", "2026-06-22T12:15:00Z");

        AggregationResult result = reducer.reduce(current, incoming);

        assertEquals(AggregationOutcome.NO_CHANGE, result.getOutcome());
        assertEquals(3L, result.getCurrentRecord().getVersion());
        assertEquals(current, result.getCurrentRecord());
    }

    @Test
    void duplicateEventAlreadyRepresentedByCurrentRecordIsIdempotent() throws Exception {
        AggregatedInvoiceRecord current = current(InvoiceStatus.VALIDATED, "2026-06-22T12:00:00Z", 1L);

        AggregationResult result = reducer.reduce(
                current,
                event(InvoiceStatus.VALIDATED, "msg-current", "2026-06-22T12:00:00Z"));

        assertEquals(AggregationOutcome.NO_CHANGE, result.getOutcome());
        assertEquals(1L, result.getCurrentRecord().getVersion());
        assertEquals(current, result.getCurrentRecord());
    }

    @Test
    void eventFieldsAreCopiedToAcceptedRecord() throws Exception {
        InvoiceEvent incoming = event(InvoiceStatus.REJECTED, "msg-rejected", "2026-06-22T12:15:00Z");
        incoming.setValidationErrors(List.of("missing JIB", "invalid total"));
        incoming.setReason("validation failed");
        incoming.setRetryCount(0);

        AggregatedInvoiceRecord record = reducer.reduce(null, incoming).getCurrentRecord();

        assertEquals("INV-1", record.getInvoiceId());
        assertEquals(InvoiceStatus.REJECTED, record.getStatus());
        assertIterableEquals(List.of("missing JIB", "invalid total"), record.getValidationErrors());
        assertEquals("validation failed", record.getReason());
        assertEquals(0, record.getRetryCount());
        assertEquals("msg-rejected", record.getLastMessageId());
        assertEquals("2026-06-22T12:15:00Z", record.getLastEventTimestamp());
        assertEquals("2026-06-22T12:30:00Z", record.getUpdatedAt());
    }

    @Test
    void malformedTimestampBlankMessageMissingInvoiceAndMismatchedIdAreRejected() throws Exception {
        assertThrows(InvoiceAggregationException.class,
                () -> reducer.reduce(null, event(InvoiceStatus.VALIDATED, "msg", "not-a-time")));

        InvoiceEvent blankMessage = event(InvoiceStatus.VALIDATED, "   ", "2026-06-22T12:00:00Z");
        assertThrows(InvoiceAggregationException.class, () -> reducer.reduce(null, blankMessage));

        InvoiceEvent missingInvoice = event(InvoiceStatus.VALIDATED, "msg", "2026-06-22T12:00:00Z");
        missingInvoice.setInvoice(null);
        assertThrows(InvoiceAggregationException.class, () -> reducer.reduce(null, missingInvoice));

        InvoiceEvent differentInvoice = event(InvoiceStatus.ENRICHED, "msg", "2026-06-22T12:15:00Z");
        differentInvoice.getInvoice().setId("OTHER");
        assertThrows(InvoiceAggregationException.class,
                () -> reducer.reduce(current(InvoiceStatus.VALIDATED, "2026-06-22T12:00:00Z", 1L),
                        differentInvoice));
    }

    @Test
    void mutationOfIncomingEventAfterReductionDoesNotChangeResult() throws Exception {
        InvoiceEvent incoming = event(InvoiceStatus.VALIDATED, "msg", "2026-06-22T12:00:00Z");
        AggregatedInvoiceRecord record = reducer.reduce(null, incoming).getCurrentRecord();

        incoming.getInvoice().getClient().setEmail("changed@example.com");
        incoming.getInvoice().getItems().get(0).setDescription("Changed");
        incoming.setReason("changed");

        assertEquals("billing@example.com", record.getInvoice().getClient().getEmail());
        assertEquals("Consulting service", record.getInvoice().getItems().get(0).getDescription());
        assertEquals("processed", record.getReason());
    }

    @Test
    void currentRecordAndResultGettersAreNeverMutableAliases() throws Exception {
        AggregatedInvoiceRecord current = current(InvoiceStatus.VALIDATED, "2026-06-22T12:00:00Z", 1L);
        AggregationResult result = reducer.reduce(
                current,
                event(InvoiceStatus.ENRICHED, "msg-enriched", "2026-06-22T12:10:00Z"));

        assertEquals(InvoiceStatus.VALIDATED, current.getStatus());
        assertEquals(1L, current.getVersion());
        assertNotSame(result.getCurrentRecord(), result.getCurrentRecord());
        AggregatedInvoiceRecord exposed = result.getCurrentRecord();
        exposed.setReason("changed externally");
        assertFalse("changed externally".equals(result.getCurrentRecord().getReason()));
    }

    private static Map<InvoiceStatus, Set<InvoiceStatus>> allowedTransitions() {
        Map<InvoiceStatus, Set<InvoiceStatus>> transitions = new EnumMap<>(InvoiceStatus.class);
        transitions.put(InvoiceStatus.VALIDATED, EnumSet.of(InvoiceStatus.VALIDATED,
                InvoiceStatus.RETRY,
                InvoiceStatus.ENRICHED,
                InvoiceStatus.FAILED,
                InvoiceStatus.PENDING_APPROVAL,
                InvoiceStatus.APPROVED,
                InvoiceStatus.REJECTED));
        transitions.put(InvoiceStatus.RETRY, EnumSet.of(InvoiceStatus.RETRY,
                InvoiceStatus.ENRICHED,
                InvoiceStatus.FAILED,
                InvoiceStatus.PENDING_APPROVAL,
                InvoiceStatus.APPROVED,
                InvoiceStatus.REJECTED));
        transitions.put(InvoiceStatus.ENRICHED, EnumSet.of(InvoiceStatus.ENRICHED,
                InvoiceStatus.PENDING_APPROVAL,
                InvoiceStatus.APPROVED,
                InvoiceStatus.REJECTED));
        transitions.put(InvoiceStatus.PENDING_APPROVAL, EnumSet.of(InvoiceStatus.PENDING_APPROVAL,
                InvoiceStatus.APPROVED,
                InvoiceStatus.REJECTED));
        transitions.put(InvoiceStatus.APPROVED, EnumSet.of(InvoiceStatus.APPROVED));
        transitions.put(InvoiceStatus.REJECTED, EnumSet.of(InvoiceStatus.REJECTED));
        transitions.put(InvoiceStatus.FAILED, EnumSet.of(InvoiceStatus.FAILED));
        return transitions;
    }

    private void assertConcurrentEnrichedAndPendingApprovalFinalState(InvoiceStatus firstToCommit)
            throws Exception {
        AtomicReference<AggregatedInvoiceRecord> state = new AtomicReference<>(
                current(InvoiceStatus.VALIDATED, "2026-06-22T12:00:00Z", 1L));
        CountDownLatch bothReadInitialState = new CountDownLatch(2);
        CountDownLatch firstCommitted = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<AggregationOutcome> enriched = executor.submit(() -> applyWithOptimisticRetry(
                    state,
                    event(InvoiceStatus.ENRICHED, "msg-enriched", "2026-06-22T12:05:00Z"),
                    firstToCommit,
                    bothReadInitialState,
                    firstCommitted));
            Future<AggregationOutcome> pending = executor.submit(() -> applyWithOptimisticRetry(
                    state,
                    event(InvoiceStatus.PENDING_APPROVAL, "msg-pending", "2026-06-22T12:10:00Z"),
                    firstToCommit,
                    bothReadInitialState,
                    firstCommitted));

            assertTrue(EnumSet.of(AggregationOutcome.UPDATED, AggregationOutcome.STALE)
                    .contains(enriched.get(WAIT_SECONDS, TimeUnit.SECONDS)));
            assertEquals(AggregationOutcome.UPDATED, pending.get(WAIT_SECONDS, TimeUnit.SECONDS));
            assertEquals(InvoiceStatus.PENDING_APPROVAL, state.get().getStatus());
        } finally {
            executor.shutdownNow();
            assertTrue(executor.awaitTermination(WAIT_SECONDS, TimeUnit.SECONDS));
        }
    }

    private AggregationOutcome applyWithOptimisticRetry(
            AtomicReference<AggregatedInvoiceRecord> state,
            InvoiceEvent event,
            InvoiceStatus firstToCommit,
            CountDownLatch bothReadInitialState,
            CountDownLatch firstCommitted) throws Exception {
        AggregatedInvoiceRecord observed = state.get();
        bothReadInitialState.countDown();
        assertTrue(bothReadInitialState.await(WAIT_SECONDS, TimeUnit.SECONDS));

        if (event.getStatus() == firstToCommit) {
            AggregationResult firstResult = reducer.reduce(observed, event);
            state.set(firstResult.getCurrentRecord());
            firstCommitted.countDown();
            return firstResult.getOutcome();
        }

        assertTrue(firstCommitted.await(WAIT_SECONDS, TimeUnit.SECONDS));
        AggregationResult staleAttempt = reducer.reduce(observed, event);
        if (state.compareAndSet(observed, staleAttempt.getCurrentRecord())) {
            return staleAttempt.getOutcome();
        }

        AggregatedInvoiceRecord latest = state.get();
        AggregationResult retried = reducer.reduce(latest, event);
        state.set(retried.getCurrentRecord());
        return retried.getOutcome();
    }

    private static void makeMateriallyDifferent(InvoiceEvent incoming) {
        incoming.setReason("updated-" + incoming.getStatus());
        if (incoming.getStatus() == InvoiceStatus.RETRY) {
            incoming.setRetryCount(2);
        }
    }

    private static AggregatedInvoiceRecord current(InvoiceStatus status, String timestamp, long version) {
        return new AggregatedInvoiceRecord(
                "INV-1",
                invoice(),
                status,
                List.of("checked"),
                "processed",
                status == InvoiceStatus.RETRY ? 1 : 0,
                "msg-current",
                timestamp,
                "2026-06-22T12:01:00Z",
                version);
    }

    private static InvoiceEvent event(InvoiceStatus status, String messageId, String timestamp) {
        return new InvoiceEvent(
                messageId,
                timestamp,
                status,
                invoice(),
                List.of("checked"),
                "processed",
                status == InvoiceStatus.RETRY ? 1 : 0);
    }

    private static Invoice invoice() {
        return new Invoice(
                "INV-1",
                new Client("Acme International", "jib-123", "billing@example.com"),
                LocalDate.of(2026, 6, 22),
                "EUR",
                List.of(new InvoiceItem("Consulting service", new BigDecimal("2.500"), new BigDecimal("49.3800"))),
                new BigDecimal("123.4500"),
                RateSource.API);
    }
}
