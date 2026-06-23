package org.unibl.etf.invoice.aggregator.notification;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.math.BigDecimal;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.MulticastSocket;
import java.net.NetworkInterface;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import org.unibl.etf.invoice.common.messaging.InvoiceStatus;
import org.unibl.etf.invoice.common.notification.ApprovedInvoiceNotification;
import org.unibl.etf.invoice.common.notification.json.ApprovedInvoiceNotificationJsonCodec;

@EnabledIfSystemProperty(named = "multicast.integration.tests", matches = "true")
class UdpMulticastInvoiceNotificationSenderIntegrationTest {
    @Test
    void sendsOneMulticastDatagram() throws Exception {
        InetAddress group = InetAddress.getByName("239.255.0.1");
        NetworkInterface networkInterface = NetworkInterface.getByInetAddress(InetAddress.getLoopbackAddress());
        assumeTrue(networkInterface != null, "loopback network interface not available");
        assumeTrue(networkInterface.isUp(), "loopback network interface is not up");
        assumeTrue(networkInterface.supportsMulticast(), "loopback network interface does not support multicast");
        int port;
        try (DatagramSocket socket = new DatagramSocket(0)) {
            port = socket.getLocalPort();
        }

        ApprovedInvoiceNotificationJsonCodec codec = new ApprovedInvoiceNotificationJsonCodec();
        ApprovedInvoiceNotification notification = new ApprovedInvoiceNotification(
                "INV-1",
                "Acme",
                new BigDecimal("123.45"),
                InvoiceStatus.APPROVED,
                "2026-06-23T10:15:30Z");
        UdpMulticastInvoiceNotificationSender sender = new UdpMulticastInvoiceNotificationSender(
                group.getHostAddress(),
                port,
                1,
                8192,
                Optional.of(networkInterface.getName()),
                codec,
                UdpMulticastInvoiceNotificationSender.MulticastSocketTransport::new);

        try (MulticastSocket receiver = new MulticastSocket(port)) {
            receiver.setSoTimeout(3000);
            receiver.joinGroup(new InetSocketAddress(group, port), networkInterface);
            try {
                sender.start();
                sender.send(notification);

                byte[] buffer = new byte[8192];
                DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
                receiver.receive(packet);

                byte[] actualBytes = new byte[packet.getLength()];
                System.arraycopy(packet.getData(), packet.getOffset(), actualBytes, 0, packet.getLength());
                ApprovedInvoiceNotification actual = codec.deserialize(actualBytes);
                assertEquals(notification, actual);
            } finally {
                receiver.leaveGroup(new InetSocketAddress(group, port), networkInterface);
                sender.close();
            }
        }
    }
}
