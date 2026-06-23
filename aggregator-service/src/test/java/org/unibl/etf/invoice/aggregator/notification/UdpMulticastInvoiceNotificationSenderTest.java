package org.unibl.etf.invoice.aggregator.notification;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.DatagramPacket;
import java.net.NetworkInterface;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

import org.unibl.etf.invoice.common.messaging.InvoiceStatus;
import org.unibl.etf.invoice.common.notification.ApprovedInvoiceNotification;
import org.unibl.etf.invoice.common.notification.json.ApprovedInvoiceNotificationJsonCodec;
import org.unibl.etf.invoice.common.notification.json.ApprovedInvoiceNotificationJsonException;

class UdpMulticastInvoiceNotificationSenderTest {
    @Test
    void lifecycleAndExactPacketBytes() throws Exception {
        RecordingFactory factory = new RecordingFactory();
        UdpMulticastInvoiceNotificationSender sender = sender(factory, new ApprovedInvoiceNotificationJsonCodec(), 8192);

        assertThrows(InvoiceNotificationException.class, () -> sender.send(notification()));
        sender.start();
        assertThrows(InvoiceNotificationException.class, sender::start);

        sender.send(notification());

        assertEquals(1, factory.transports.size());
        assertEquals(1, factory.transports.getFirst().packets.size());
        DatagramPacket packet = factory.transports.getFirst().packets.getFirst();
        byte[] expected = new ApprovedInvoiceNotificationJsonCodec().serialize(notification());
        assertArrayEquals(expected, bytes(packet));
        assertEquals(expected.length, packet.getLength());
        assertEquals("239.0.0.1", packet.getAddress().getHostAddress());
        assertEquals(4446, packet.getPort());
        assertEquals(1, factory.ttl);

        sender.close();
        sender.close();
        assertTrue(factory.transports.getFirst().closed);
        assertThrows(InvoiceNotificationException.class, () -> sender.send(notification()));
    }

    @Test
    void startAfterCloseOversizedPayloadAndInvalidInterfaceAreRejected() {
        UdpMulticastInvoiceNotificationSender sender = sender(new RecordingFactory(),
                new ApprovedInvoiceNotificationJsonCodec(),
                8192);
        sender.close();
        assertThrows(InvoiceNotificationException.class, sender::start);

        UdpMulticastInvoiceNotificationSender oversized = sender(
                new RecordingFactory(),
                new FixedPayloadCodec(new byte[11]),
                10);
        assertDoesNotThrow(oversized::start);
        assertThrows(InvoiceNotificationException.class, () -> oversized.send(notification()));
        oversized.close();

        UdpMulticastInvoiceNotificationSender invalidInterface = new UdpMulticastInvoiceNotificationSender(
                "239.0.0.1",
                4446,
                1,
                8192,
                Optional.of("definitely-missing-interface"),
                new ApprovedInvoiceNotificationJsonCodec(),
                new RecordingFactory());
        assertThrows(InvoiceNotificationException.class, invalidInterface::start);
    }

    @Test
    void concurrentSendsProduceCompletePackets() throws Exception {
        RecordingFactory factory = new RecordingFactory();
        UdpMulticastInvoiceNotificationSender sender = sender(factory, new ApprovedInvoiceNotificationJsonCodec(), 8192);
        sender.start();

        int count = 12;
        ExecutorService executor = Executors.newFixedThreadPool(count);
        CountDownLatch ready = new CountDownLatch(count);
        CountDownLatch start = new CountDownLatch(1);
        try {
            for (int i = 0; i < count; i++) {
                executor.submit(() -> {
                    ready.countDown();
                    assertTrue(start.await(5, TimeUnit.SECONDS));
                    sender.send(notification());
                    return null;
                });
            }
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();
        } finally {
            executor.shutdown();
            assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS));
            sender.close();
        }

        byte[] expected = new ApprovedInvoiceNotificationJsonCodec().serialize(notification());
        assertEquals(count, factory.transports.getFirst().packets.size());
        for (DatagramPacket packet : factory.transports.getFirst().packets) {
            assertArrayEquals(expected, bytes(packet));
        }
    }

    private static UdpMulticastInvoiceNotificationSender sender(
            RecordingFactory factory,
            ApprovedInvoiceNotificationJsonCodec codec,
            int maxPacketBytes) {
        return new UdpMulticastInvoiceNotificationSender(
                "239.0.0.1",
                4446,
                1,
                maxPacketBytes,
                Optional.empty(),
                codec,
                factory);
    }

    private static byte[] bytes(DatagramPacket packet) {
        byte[] copy = new byte[packet.getLength()];
        System.arraycopy(packet.getData(), packet.getOffset(), copy, 0, packet.getLength());
        return copy;
    }

    private static ApprovedInvoiceNotification notification() {
        return new ApprovedInvoiceNotification(
                "INV-1",
                "Acme",
                new BigDecimal("123.45"),
                InvoiceStatus.APPROVED,
                "2026-06-23T10:15:30Z");
    }

    private static final class RecordingFactory implements UdpMulticastInvoiceNotificationSender.DatagramTransportFactory {
        private final List<RecordingTransport> transports = new ArrayList<>();
        private int ttl;

        @Override
        public UdpMulticastInvoiceNotificationSender.DatagramTransport create(
                int ttl,
                NetworkInterface networkInterface) {
            this.ttl = ttl;
            RecordingTransport transport = new RecordingTransport();
            transports.add(transport);
            return transport;
        }
    }

    private static final class RecordingTransport implements UdpMulticastInvoiceNotificationSender.DatagramTransport {
        private final List<DatagramPacket> packets = new ArrayList<>();
        private boolean closed;

        @Override
        public void send(DatagramPacket packet) throws IOException {
            byte[] data = bytes(packet);
            packets.add(new DatagramPacket(data, data.length, packet.getAddress(), packet.getPort()));
        }

        @Override
        public void close() {
            closed = true;
        }
    }

    private static final class FixedPayloadCodec extends ApprovedInvoiceNotificationJsonCodec {
        private final byte[] payload;

        private FixedPayloadCodec(byte[] payload) {
            this.payload = payload;
        }

        @Override
        public byte[] serialize(ApprovedInvoiceNotification notification)
                throws ApprovedInvoiceNotificationJsonException {
            return payload;
        }
    }
}
