package org.unibl.etf.invoice.approval;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

class ApprovalApplicationTest {
    @Test
    void runtimeStartsPublisherBeforeConsumerAndClosesInReverseOrder() throws Exception {
        CopyOnWriteArrayList<String> events = new CopyOnWriteArrayList<>();
        ApprovalApplication.ApprovalServiceRuntime runtime = new ApprovalApplication.ApprovalServiceRuntime(
                resource("publisher", events),
                resource("consumer", events),
                new CountDownLatch(1));

        runtime.start();
        runtime.close();
        runtime.close();

        assertEquals(List.of("start:publisher", "start:consumer", "close:consumer", "close:publisher"), events);
    }

    @Test
    void runtimeCleansStartedPublisherWhenConsumerStartupFails() {
        CopyOnWriteArrayList<String> events = new CopyOnWriteArrayList<>();
        ApprovalApplication.StartableResource failingConsumer = new ApprovalApplication.StartableResource() {
            @Override
            public void start() throws Exception {
                events.add("start:consumer");
                throw new IllegalStateException("consumer failed");
            }

            @Override
            public void close() {
                events.add("close:consumer");
            }
        };
        ApprovalApplication.ApprovalServiceRuntime runtime = new ApprovalApplication.ApprovalServiceRuntime(
                resource("publisher", events),
                failingConsumer,
                new CountDownLatch(1));

        assertThrows(IllegalStateException.class, runtime::start);

        assertEquals(List.of("start:publisher", "start:consumer", "close:publisher"), events);
    }

    @Test
    void closeReleasesKeepAliveLatch() throws Exception {
        CountDownLatch keepAlive = new CountDownLatch(1);
        ApprovalApplication.ApprovalServiceRuntime runtime = new ApprovalApplication.ApprovalServiceRuntime(
                resource("publisher", new CopyOnWriteArrayList<>()),
                resource("consumer", new CopyOnWriteArrayList<>()),
                keepAlive);

        runtime.close();

        assertTrue(keepAlive.await(1, TimeUnit.SECONDS));
    }

    private static ApprovalApplication.StartableResource resource(String name, CopyOnWriteArrayList<String> events) {
        return new ApprovalApplication.StartableResource() {
            @Override
            public void start() {
                events.add("start:" + name);
            }

            @Override
            public void close() {
                events.add("close:" + name);
            }
        };
    }
}
