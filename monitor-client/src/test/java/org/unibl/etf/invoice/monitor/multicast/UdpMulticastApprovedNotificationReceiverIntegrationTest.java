package org.unibl.etf.invoice.monitor.multicast;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.math.BigDecimal;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.MulticastSocket;
import java.net.NetworkInterface;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import org.unibl.etf.invoice.common.messaging.InvoiceStatus;
import org.unibl.etf.invoice.common.notification.ApprovedInvoiceNotification;
import org.unibl.etf.invoice.common.notification.json.ApprovedInvoiceNotificationJsonCodec;

@EnabledIfSystemProperty(named = "multicast.integration.tests", matches = "true")
class UdpMulticastApprovedNotificationReceiverIntegrationTest {
    @Test
    void oneReceiverReceivesValidNotification() throws Exception {
        NetworkInterface loopback = loopbackMulticastInterface();
        int port = freePort();
        InetAddress group = InetAddress.getByName("239.255.0.2");
        ApprovedInvoiceNotificationJsonCodec codec = new ApprovedInvoiceNotificationJsonCodec();
        RecordingListener listener = new RecordingListener(1);
        UdpMulticastApprovedNotificationReceiver receiver = receiver(port, loopback, listener);

        try {
            receiver.start();
            send(group, port, loopback, codec.serialize(notification("INV-1")));
            assertTrue(listener.notificationsReceived.await(3, TimeUnit.SECONDS));
            assertEquals("INV-1", listener.notifications.getFirst().getInvoiceId());
        } finally {
            receiver.close();
        }
    }

    @Test
    void twoIndependentReceiversOnSamePortReceiveDatagram() throws Exception {
        NetworkInterface loopback = loopbackMulticastInterface();
        int port = freePort();
        InetAddress group = InetAddress.getByName("239.255.0.2");
        ApprovedInvoiceNotificationJsonCodec codec = new ApprovedInvoiceNotificationJsonCodec();
        RecordingListener first = new RecordingListener(1);
        RecordingListener second = new RecordingListener(1);
        UdpMulticastApprovedNotificationReceiver firstReceiver = receiver(port, loopback, first);
        UdpMulticastApprovedNotificationReceiver secondReceiver = receiver(port, loopback, second);

        try {
            firstReceiver.start();
            secondReceiver.start();
            send(group, port, loopback, codec.serialize(notification("INV-2")));
            assertTrue(first.notificationsReceived.await(3, TimeUnit.SECONDS));
            assertTrue(second.notificationsReceived.await(3, TimeUnit.SECONDS));
        } finally {
            firstReceiver.close();
            secondReceiver.close();
        }
    }

    @Test
    void malformedPacketDoesNotStopReceiverAndShutdownIsBounded() throws Exception {
        NetworkInterface loopback = loopbackMulticastInterface();
        int port = freePort();
        InetAddress group = InetAddress.getByName("239.255.0.2");
        ApprovedInvoiceNotificationJsonCodec codec = new ApprovedInvoiceNotificationJsonCodec();
        RecordingListener listener = new RecordingListener(1);
        UdpMulticastApprovedNotificationReceiver receiver = receiver(port, loopback, listener);

        receiver.start();
        send(group, port, loopback, "{bad".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        assertTrue(listener.malformedReceived.await(3, TimeUnit.SECONDS));
        send(group, port, loopback, codec.serialize(notification("INV-3")));
        assertTrue(listener.notificationsReceived.await(3, TimeUnit.SECONDS));

        long started = System.nanoTime();
        receiver.close();
        long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
        assertTrue(elapsedMs < 3000);
        assertTrue(listener.stopped.await(3, TimeUnit.SECONDS));
    }

    private static UdpMulticastApprovedNotificationReceiver receiver(
            int port,
            NetworkInterface networkInterface,
            RecordingListener listener) {
        return new UdpMulticastApprovedNotificationReceiver(
                "239.255.0.2",
                port,
                Optional.of(networkInterface.getName()),
                250,
                65536,
                8192,
                1000,
                new ApprovedInvoiceNotificationJsonCodec(),
                listener,
                Clock.systemUTC(),
                UdpMulticastApprovedNotificationReceiver.MulticastSocketTransport::new);
    }

    private static NetworkInterface loopbackMulticastInterface() throws Exception {
        NetworkInterface networkInterface = NetworkInterface.getByInetAddress(InetAddress.getLoopbackAddress());
        assumeTrue(networkInterface != null, "loopback network interface not available");
        assumeTrue(networkInterface.isUp(), "loopback network interface is not up");
        assumeTrue(networkInterface.supportsMulticast(), "loopback network interface does not support multicast");
        return networkInterface;
    }

    private static int freePort() throws Exception {
        try (DatagramSocket socket = new DatagramSocket(0)) {
            return socket.getLocalPort();
        }
    }

    private static void send(InetAddress group, int port, NetworkInterface networkInterface, byte[] payload)
            throws Exception {
        try (MulticastSocket sender = new MulticastSocket()) {
            sender.setTimeToLive(1);
            sender.setNetworkInterface(networkInterface);
            sender.send(new DatagramPacket(payload, payload.length, new InetSocketAddress(group, port)));
        }
    }

    private static ApprovedInvoiceNotification notification(String invoiceId) {
        return new ApprovedInvoiceNotification(
                invoiceId,
                "Acme",
                new BigDecimal("123.45"),
                InvoiceStatus.APPROVED,
                "2026-06-23T10:15:30Z");
    }

    private static final class RecordingListener implements ApprovedNotificationListener {
        private final CountDownLatch notificationsReceived;
        private final CountDownLatch malformedReceived = new CountDownLatch(1);
        private final CountDownLatch stopped = new CountDownLatch(1);
        private final List<ApprovedInvoiceNotification> notifications = new ArrayList<>();

        RecordingListener(int expectedNotifications) {
            notificationsReceived = new CountDownLatch(expectedNotifications);
        }

        @Override
        public void onNotification(ApprovedInvoiceNotification notification, Instant receivedAt) {
            notifications.add(notification);
            notificationsReceived.countDown();
        }

        @Override
        public void onMalformedDatagram(int byteLength, Throwable cause) {
            malformedReceived.countDown();
        }

        @Override
        public void onReceiverFailure(Throwable cause) {
        }

        @Override
        public void onReceiverStopped() {
            stopped.countDown();
        }
    }
}
