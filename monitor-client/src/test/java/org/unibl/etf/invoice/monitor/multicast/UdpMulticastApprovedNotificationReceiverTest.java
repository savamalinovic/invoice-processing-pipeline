package org.unibl.etf.invoice.monitor.multicast;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.DatagramPacket;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

import org.unibl.etf.invoice.common.messaging.InvoiceStatus;
import org.unibl.etf.invoice.common.notification.ApprovedInvoiceNotification;
import org.unibl.etf.invoice.common.notification.json.ApprovedInvoiceNotificationJsonCodec;

class UdpMulticastApprovedNotificationReceiverTest {
    private static final Instant NOW = Instant.parse("2026-06-23T10:20:30Z");

    @Test
    void nullDependenciesAreRejected() {
        RecordingListener listener = new RecordingListener();
        ApprovedInvoiceNotificationJsonCodec codec = new ApprovedInvoiceNotificationJsonCodec();
        Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);

        assertThrows(NullPointerException.class,
                () -> new UdpMulticastApprovedNotificationReceiver(null, codec, listener, clock));
        assertThrows(NullPointerException.class,
                () -> receiver(new RecordingTransport(), null, listener, clock));
        assertThrows(NullPointerException.class,
                () -> receiver(new RecordingTransport(), codec, null, clock));
        assertThrows(NullPointerException.class,
                () -> receiver(new RecordingTransport(), codec, listener, null));
    }

    @Test
    void lifecycleStartRepeatedStartAndClose() throws Exception {
        RecordingTransport transport = new RecordingTransport();
        RecordingListener listener = new RecordingListener();
        UdpMulticastApprovedNotificationReceiver receiver = receiver(transport, listener);

        receiver.start();

        assertTrue(receiver.isRunning());
        assertTrue(transport.joined);
        assertEquals(4446, transport.port);
        assertEquals(1000, transport.socketTimeoutMs);
        assertEquals(65536, transport.receiveBufferBytes);
        assertThrows(MonitorReceiverException.class, receiver::start);

        receiver.close();
        receiver.close();

        assertFalse(receiver.isRunning());
        assertTrue(transport.left);
        assertTrue(transport.closed);
        assertThrows(MonitorReceiverException.class, receiver::start);
        assertTrue(listener.stopped.await(2, TimeUnit.SECONDS));
    }

    @Test
    void validNotificationUsesExactDatagramLengthAndSuppliedClock() throws Exception {
        RecordingTransport transport = new RecordingTransport();
        RecordingListener listener = new RecordingListener();
        UdpMulticastApprovedNotificationReceiver receiver = receiver(transport, listener);
        receiver.start();

        byte[] valid = codec().serialize(notification("INV-1", "2026-06-23T10:15:30Z"));
        byte[] padded = new byte[valid.length + 20];
        System.arraycopy(valid, 0, padded, 0, valid.length);
        byte[] trailingGarbage = " not-json".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        System.arraycopy(trailingGarbage, 0, padded, valid.length, trailingGarbage.length);
        transport.deliver(new DatagramPacket(padded, valid.length));

        assertTrue(listener.notificationLatch.await(2, TimeUnit.SECONDS));
        receiver.close();

        assertEquals(1, listener.notifications.size());
        assertEquals("INV-1", listener.notifications.getFirst().getInvoiceId());
        assertEquals(NOW, listener.receivedAt.getFirst());
    }

    @Test
    void emptyOversizedAndMalformedDatagramsDoNotStopLoop() throws Exception {
        RecordingTransport transport = new RecordingTransport();
        RecordingListener listener = new RecordingListener();
        UdpMulticastApprovedNotificationReceiver receiver = receiver(transport, listener);
        receiver.start();

        transport.deliver(new DatagramPacket(new byte[0], 0));
        transport.deliver(new DatagramPacket(new byte[8193], 8193));
        transport.deliver(new DatagramPacket("{bad json".getBytes(java.nio.charset.StandardCharsets.UTF_8), 9));
        transport.deliver(new DatagramPacket(codec().serialize(notification("INV-2", "2026-06-23T10:16:30Z")),
                codec().serialize(notification("INV-2", "2026-06-23T10:16:30Z")).length));

        assertTrue(listener.awaitMalformed(3));
        assertTrue(listener.notificationLatch.await(2, TimeUnit.SECONDS));
        receiver.close();

        assertEquals(3, listener.malformedByteLengths.size());
        assertEquals("INV-2", listener.notifications.getFirst().getInvoiceId());
    }

    @Test
    void listenerExceptionDoesNotStopReceiver() throws Exception {
        RecordingTransport transport = new RecordingTransport();
        RecordingListener listener = new RecordingListener();
        listener.throwOnNotification = true;
        UdpMulticastApprovedNotificationReceiver receiver = receiver(transport, listener);
        receiver.start();

        byte[] first = codec().serialize(notification("INV-1", "2026-06-23T10:15:30Z"));
        byte[] second = codec().serialize(notification("INV-2", "2026-06-23T10:16:30Z"));
        transport.deliver(new DatagramPacket(first, first.length));
        transport.deliver(new DatagramPacket(second, second.length));

        assertTrue(listener.awaitNotifications(2));
        receiver.close();

        assertEquals(2, listener.notifications.size());
    }

    @Test
    void receiverFailureIsReportedAndDiagnosticsDoNotContainJsonOrCredentials() throws Exception {
        RecordingTransport transport = new RecordingTransport();
        RecordingListener listener = new RecordingListener();
        UdpMulticastApprovedNotificationReceiver receiver = receiver(transport, listener);
        receiver.start();

        transport.fail(new IOException("network failure with password omitted"));

        assertTrue(listener.failureLatch.await(2, TimeUnit.SECONDS));
        assertTrue(listener.stopped.await(2, TimeUnit.SECONDS));

        String text = listener.failure.getMessage();
        assertFalse(text.contains("{\"invoiceId\""));
        assertFalse(text.contains("credential="));
        receiver.close();
    }

    @Test
    void closeBeforeStartAndStartAfterCloseAreHandled() {
        UdpMulticastApprovedNotificationReceiver receiver = receiver(new RecordingTransport(), new RecordingListener());

        assertDoesNotThrow(receiver::close);
        assertThrows(MonitorReceiverException.class, receiver::start);
    }

    private static UdpMulticastApprovedNotificationReceiver receiver(
            RecordingTransport transport,
            RecordingListener listener) {
        return receiver(transport, codec(), listener, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private static UdpMulticastApprovedNotificationReceiver receiver(
            RecordingTransport transport,
            ApprovedInvoiceNotificationJsonCodec codec,
            RecordingListener listener,
            Clock clock) {
        return new UdpMulticastApprovedNotificationReceiver(
                "239.0.0.1",
                4446,
                Optional.empty(),
                1000,
                65536,
                8192,
                500,
                codec,
                listener,
                clock,
                (port, socketTimeoutMs, receiveBufferBytes) -> {
                    transport.port = port;
                    transport.socketTimeoutMs = socketTimeoutMs;
                    transport.receiveBufferBytes = receiveBufferBytes;
                    return transport;
                });
    }

    private static ApprovedInvoiceNotificationJsonCodec codec() {
        return new ApprovedInvoiceNotificationJsonCodec();
    }

    private static ApprovedInvoiceNotification notification(String invoiceId, String timestamp) {
        return new ApprovedInvoiceNotification(
                invoiceId,
                "Acme",
                new BigDecimal("123.45"),
                InvoiceStatus.APPROVED,
                timestamp);
    }

    private static final class RecordingTransport
            implements UdpMulticastApprovedNotificationReceiver.MulticastTransport {
        private final BlockingQueue<Object> datagrams = new LinkedBlockingQueue<>();
        private volatile boolean closed;
        private volatile boolean joined;
        private volatile boolean left;
        private int port;
        private int socketTimeoutMs;
        private int receiveBufferBytes;

        @Override
        public void join(InetAddress group, int port, NetworkInterface networkInterface) {
            joined = true;
        }

        @Override
        public void leave(InetAddress group, int port, NetworkInterface networkInterface) {
            left = true;
        }

        @Override
        public void receive(DatagramPacket packet) throws IOException {
            if (closed) {
                throw new SocketException("closed");
            }
            Object item;
            try {
                item = datagrams.poll(50, TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new SocketException("interrupted");
            }
            if (item == null) {
                throw new SocketTimeoutException("timeout");
            }
            if (item instanceof IOException exception) {
                throw exception;
            }
            DatagramPacket source = (DatagramPacket) item;
            assertTrue(packet.getData().length >= source.getLength());
            System.arraycopy(source.getData(), source.getOffset(), packet.getData(), 0, source.getLength());
            packet.setLength(source.getLength());
        }

        @Override
        public boolean isClosed() {
            return closed;
        }

        @Override
        public void close() {
            closed = true;
        }

        void deliver(DatagramPacket packet) {
            byte[] copy = new byte[packet.getLength()];
            System.arraycopy(packet.getData(), packet.getOffset(), copy, 0, packet.getLength());
            datagrams.add(new DatagramPacket(copy, copy.length));
        }

        void fail(IOException exception) {
            datagrams.add(exception);
        }
    }

    private static final class RecordingListener implements ApprovedNotificationListener {
        private final List<ApprovedInvoiceNotification> notifications = new ArrayList<>();
        private final List<Instant> receivedAt = new ArrayList<>();
        private final List<Integer> malformedByteLengths = new ArrayList<>();
        private final CountDownLatch notificationLatch = new CountDownLatch(1);
        private final CountDownLatch failureLatch = new CountDownLatch(1);
        private final CountDownLatch stopped = new CountDownLatch(1);
        private volatile Throwable failure;
        private volatile boolean throwOnNotification;

        @Override
        public void onNotification(ApprovedInvoiceNotification notification, Instant receivedAt) {
            notifications.add(notification);
            this.receivedAt.add(receivedAt);
            notificationLatch.countDown();
            if (throwOnNotification) {
                throw new IllegalStateException("listener failure");
            }
        }

        @Override
        public void onMalformedDatagram(int byteLength, Throwable cause) {
            malformedByteLengths.add(byteLength);
        }

        @Override
        public void onReceiverFailure(Throwable cause) {
            failure = cause;
            failureLatch.countDown();
        }

        @Override
        public void onReceiverStopped() {
            stopped.countDown();
        }

        boolean awaitMalformed(int expected) throws InterruptedException {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
            while (System.nanoTime() < deadline) {
                if (malformedByteLengths.size() >= expected) {
                    return true;
                }
                TimeUnit.MILLISECONDS.sleep(10);
            }
            return false;
        }

        boolean awaitNotifications(int expected) throws InterruptedException {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
            while (System.nanoTime() < deadline) {
                if (notifications.size() >= expected) {
                    return true;
                }
                TimeUnit.MILLISECONDS.sleep(10);
            }
            return false;
        }
    }
}
