package org.unibl.etf.invoice.aggregator.notification;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.InetAddress;
import java.net.MulticastSocket;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.unibl.etf.invoice.aggregator.config.AggregatorConfig;
import org.unibl.etf.invoice.common.notification.ApprovedInvoiceNotification;
import org.unibl.etf.invoice.common.notification.json.ApprovedInvoiceNotificationJsonCodec;
import org.unibl.etf.invoice.common.notification.json.ApprovedInvoiceNotificationJsonException;

public class UdpMulticastInvoiceNotificationSender implements InvoiceNotificationSender {
    private static final Logger LOGGER = LoggerFactory.getLogger(UdpMulticastInvoiceNotificationSender.class);
    private static final int MAX_UDP_PAYLOAD_BYTES = 65507;

    private final String group;
    private final int port;
    private final int ttl;
    private final int maxPacketBytes;
    private final Optional<String> networkInterfaceName;
    private final ApprovedInvoiceNotificationJsonCodec codec;
    private final DatagramTransportFactory transportFactory;
    private final AtomicBoolean started = new AtomicBoolean(false);
    private final AtomicBoolean closed = new AtomicBoolean(false);
    private final Object sendLock = new Object();

    private DatagramTransport transport;
    private InetAddress groupAddress;

    public UdpMulticastInvoiceNotificationSender(
            AggregatorConfig config,
            ApprovedInvoiceNotificationJsonCodec codec) {
        this(
                config.getMulticastGroup(),
                config.getMulticastPort(),
                config.getMulticastTtl(),
                config.getMulticastMaxPacketBytes(),
                config.getMulticastNetworkInterface(),
                codec,
                MulticastSocketTransport::new);
    }

    UdpMulticastInvoiceNotificationSender(
            String group,
            int port,
            int ttl,
            int maxPacketBytes,
            Optional<String> networkInterfaceName,
            ApprovedInvoiceNotificationJsonCodec codec,
            DatagramTransportFactory transportFactory) {
        this.group = requireNotBlank(group, "group");
        this.port = requireRange(port, "port", 1, 65535);
        this.ttl = requireRange(ttl, "ttl", 0, 255);
        this.maxPacketBytes = requireRange(maxPacketBytes, "maxPacketBytes", 1, MAX_UDP_PAYLOAD_BYTES);
        this.networkInterfaceName = Objects.requireNonNull(networkInterfaceName, "networkInterfaceName must not be null");
        this.codec = Objects.requireNonNull(codec, "codec must not be null");
        this.transportFactory = Objects.requireNonNull(transportFactory, "transportFactory must not be null");
    }

    @Override
    public void start() throws InvoiceNotificationException {
        if (closed.get()) {
            throw new InvoiceNotificationException("UDP multicast sender is closed");
        }
        if (!started.compareAndSet(false, true)) {
            throw new InvoiceNotificationException("UDP multicast sender is already started");
        }
        try {
            groupAddress = InetAddress.getByName(group);
            if (!groupAddress.isMulticastAddress()) {
                throw new InvoiceNotificationException("Configured multicast group is not multicast");
            }
            NetworkInterface networkInterface = resolveNetworkInterface();
            transport = transportFactory.create(ttl, networkInterface);
            LOGGER.info("UDP multicast notification sender started group={} port={} ttl={}", group, port, ttl);
            if (networkInterface == null) {
                LOGGER.warn("No multicast network interface configured; using operating system default");
            } else {
                LOGGER.debug("UDP multicast network interface selected name={}", networkInterface.getName());
            }
        } catch (InvoiceNotificationException e) {
            started.set(false);
            LOGGER.error("UDP multicast sender startup failure group={} port={}", group, port, e);
            throw e;
        } catch (IOException | RuntimeException e) {
            started.set(false);
            LOGGER.error("UDP multicast sender startup failure group={} port={}", group, port, e);
            throw new InvoiceNotificationException("Could not start UDP multicast sender", e);
        }
    }

    @Override
    public void send(ApprovedInvoiceNotification notification) throws InvoiceNotificationException {
        Objects.requireNonNull(notification, "notification must not be null");
        if (closed.get()) {
            throw new InvoiceNotificationException("UDP multicast sender is closed");
        }
        if (!started.get() || transport == null || groupAddress == null) {
            throw new InvoiceNotificationException("UDP multicast sender is not started");
        }

        byte[] payload;
        try {
            payload = codec.serialize(notification);
        } catch (ApprovedInvoiceNotificationJsonException e) {
            LOGGER.error("Approved notification serialization failure invoiceId={}", notification.getInvoiceId(), e);
            throw new InvoiceNotificationException("Could not serialize approved notification", e);
        }
        LOGGER.debug("Approved notification encoded length invoiceId={} bytes={}",
                notification.getInvoiceId(),
                payload.length);
        if (payload.length > maxPacketBytes || payload.length > MAX_UDP_PAYLOAD_BYTES) {
            throw new InvoiceNotificationException("Approved notification payload exceeds configured UDP limit");
        }

        DatagramPacket packet = new DatagramPacket(payload, payload.length, groupAddress, port);
        synchronized (sendLock) {
            try {
                transport.send(packet);
                LOGGER.info("Approved notification sent invoiceId={} totalBAM={}",
                        notification.getInvoiceId(),
                        notification.getTotalBam().toPlainString());
                LOGGER.debug("UDP multicast packet sent invoiceId={} bytes={} group={} port={}",
                        notification.getInvoiceId(),
                        payload.length,
                        group,
                        port);
            } catch (IOException e) {
                LOGGER.error("UDP send failure invoiceId={}", notification.getInvoiceId(), e);
                throw new InvoiceNotificationException("Could not send UDP approved notification", e);
            }
        }
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        DatagramTransport current = transport;
        if (current != null) {
            current.close();
        }
        LOGGER.info("UDP multicast notification sender closed");
    }

    private NetworkInterface resolveNetworkInterface() throws IOException, InvoiceNotificationException {
        if (networkInterfaceName.isEmpty()) {
            return null;
        }
        NetworkInterface networkInterface = NetworkInterface.getByName(networkInterfaceName.get());
        if (networkInterface == null) {
            throw new InvoiceNotificationException(
                    "Configured multicast network interface not found name=" + networkInterfaceName.get());
        }
        try {
            if (!networkInterface.isUp()) {
                throw new InvoiceNotificationException(
                        "Configured multicast network interface is not up name=" + networkInterface.getName());
            }
        } catch (SocketException e) {
            LOGGER.warn("Could not verify multicast network interface state name={}", networkInterface.getName(), e);
            throw e;
        }
        return networkInterface;
    }

    private static String requireNotBlank(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value;
    }

    private static int requireRange(int value, String name, int minimum, int maximum) {
        if (value < minimum || value > maximum) {
            throw new IllegalArgumentException(name + " must be between " + minimum + " and " + maximum);
        }
        return value;
    }

    interface DatagramTransport extends AutoCloseable {
        void send(DatagramPacket packet) throws IOException;

        @Override
        void close();
    }

    @FunctionalInterface
    interface DatagramTransportFactory {
        DatagramTransport create(int ttl, NetworkInterface networkInterface) throws IOException;
    }

    static final class MulticastSocketTransport implements DatagramTransport {
        private final MulticastSocket socket;

        MulticastSocketTransport(int ttl, NetworkInterface networkInterface) throws IOException {
            this.socket = new MulticastSocket();
            this.socket.setTimeToLive(ttl);
            if (networkInterface != null) {
                this.socket.setNetworkInterface(networkInterface);
            }
        }

        @Override
        public void send(DatagramPacket packet) throws IOException {
            socket.send(packet);
        }

        @Override
        public void close() {
            socket.close();
        }
    }
}
