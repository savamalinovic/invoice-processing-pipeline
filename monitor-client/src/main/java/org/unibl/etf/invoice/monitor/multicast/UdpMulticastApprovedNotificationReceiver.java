package org.unibl.etf.invoice.monitor.multicast;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.time.Clock;
import java.time.Instant;
import java.util.Arrays;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.unibl.etf.invoice.common.notification.ApprovedInvoiceNotification;
import org.unibl.etf.invoice.common.notification.json.ApprovedInvoiceNotificationJsonCodec;
import org.unibl.etf.invoice.common.notification.json.ApprovedInvoiceNotificationJsonException;
import org.unibl.etf.invoice.monitor.config.MonitorConfig;

public final class UdpMulticastApprovedNotificationReceiver implements ApprovedNotificationReceiver {
    private static final Logger LOGGER =
            LoggerFactory.getLogger(UdpMulticastApprovedNotificationReceiver.class);

    private final String group;
    private final int port;
    private final Optional<String> networkInterfaceName;
    private final int socketTimeoutMs;
    private final int receiveBufferBytes;
    private final int maxPacketBytes;
    private final int shutdownTimeoutMs;
    private final ApprovedInvoiceNotificationJsonCodec codec;
    private final ApprovedNotificationListener listener;
    private final Clock clock;
    private final MulticastTransportFactory transportFactory;
    private final AtomicBoolean started = new AtomicBoolean(false);
    private final AtomicBoolean closed = new AtomicBoolean(false);
    private final AtomicBoolean shutdownRequested = new AtomicBoolean(false);
    private final AtomicBoolean running = new AtomicBoolean(false);

    private final Object lifecycleLock = new Object();
    private MulticastTransport transport;
    private InetAddress groupAddress;
    private NetworkInterface networkInterface;
    private Thread receiverThread;

    public UdpMulticastApprovedNotificationReceiver(
            MonitorConfig config,
            ApprovedInvoiceNotificationJsonCodec codec,
            ApprovedNotificationListener listener,
            Clock clock) {
        this(
                Objects.requireNonNull(config, "config must not be null").getMulticastGroup(),
                config.getMulticastPort(),
                config.getMulticastNetworkInterface(),
                config.getMulticastSocketTimeoutMs(),
                config.getMulticastReceiveBufferBytes(),
                config.getMulticastMaxPacketBytes(),
                config.getShutdownTimeoutMs(),
                codec,
                listener,
                clock,
                MulticastSocketTransport::new);
    }

    UdpMulticastApprovedNotificationReceiver(
            String group,
            int port,
            Optional<String> networkInterfaceName,
            int socketTimeoutMs,
            int receiveBufferBytes,
            int maxPacketBytes,
            int shutdownTimeoutMs,
            ApprovedInvoiceNotificationJsonCodec codec,
            ApprovedNotificationListener listener,
            Clock clock,
            MulticastTransportFactory transportFactory) {
        this.group = requireNotBlank(group, "group");
        this.port = requireRange(port, "port", 1, 65535);
        this.networkInterfaceName = Objects.requireNonNull(
                networkInterfaceName,
                "networkInterfaceName must not be null");
        this.socketTimeoutMs = requirePositive(socketTimeoutMs, "socketTimeoutMs");
        this.receiveBufferBytes = requirePositive(receiveBufferBytes, "receiveBufferBytes");
        this.maxPacketBytes = requireRange(maxPacketBytes, "maxPacketBytes", 1, 65507);
        if (receiveBufferBytes < maxPacketBytes) {
            throw new IllegalArgumentException("receiveBufferBytes must be at least maxPacketBytes");
        }
        this.shutdownTimeoutMs = requirePositive(shutdownTimeoutMs, "shutdownTimeoutMs");
        this.codec = Objects.requireNonNull(codec, "codec must not be null");
        this.listener = Objects.requireNonNull(listener, "listener must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.transportFactory = Objects.requireNonNull(transportFactory, "transportFactory must not be null");
    }

    @Override
    public void start() throws MonitorReceiverException {
        synchronized (lifecycleLock) {
            if (closed.get()) {
                throw new MonitorReceiverException("UDP multicast receiver is closed");
            }
            if (!started.compareAndSet(false, true)) {
                throw new MonitorReceiverException("UDP multicast receiver is already started");
            }
            shutdownRequested.set(false);
            try {
                groupAddress = InetAddress.getByName(group);
                if (!groupAddress.isMulticastAddress()) {
                    throw new MonitorReceiverException("Configured group is not multicast");
                }
                networkInterface = resolveNetworkInterface();
                MulticastTransport createdTransport = transportFactory.create(
                        port,
                        socketTimeoutMs,
                        receiveBufferBytes);
                transport = createdTransport;
                LOGGER.info("Monitor UDP socket bound group={} port={} receiveBufferBytes={}",
                        group,
                        port,
                        receiveBufferBytes);
                createdTransport.join(groupAddress, port, networkInterface);
                LOGGER.info("Monitor multicast group joined group={} port={} interface={}",
                        group,
                        port,
                        networkInterface == null ? "default" : networkInterface.getName());
                receiverThread = new Thread(this::receiveLoop, "monitor-client-multicast-receiver");
                receiverThread.setDaemon(true);
                running.set(true);
                receiverThread.start();
                LOGGER.info("Monitor multicast receiver thread started group={} port={}", group, port);
            } catch (MonitorReceiverException e) {
                started.set(false);
                running.set(false);
                cleanupPartialResources();
                LOGGER.error("Monitor receiver startup failure group={} port={}", group, port, e);
                throw e;
            } catch (IOException | RuntimeException e) {
                started.set(false);
                running.set(false);
                cleanupPartialResources();
                LOGGER.error("Monitor receiver startup failure group={} port={}", group, port, e);
                throw new MonitorReceiverException("Could not start UDP multicast receiver", e);
            }
        }
    }

    @Override
    public boolean isRunning() {
        return running.get();
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        shutdownRequested.set(true);
        LOGGER.info("Monitor multicast receiver shutdown started group={} port={}", group, port);
        MulticastTransport currentTransport = transport;
        if (currentTransport != null) {
            try {
                currentTransport.leave(groupAddress, port, networkInterface);
            } catch (IOException | RuntimeException e) {
                LOGGER.warn("Monitor multicast leave failed group={} port={}", group, port, e);
            }
            try {
                currentTransport.close();
            } catch (RuntimeException e) {
                LOGGER.warn("Monitor multicast socket close failed group={} port={}", group, port, e);
            }
        }
        Thread currentThread = receiverThread;
        if (currentThread != null && currentThread != Thread.currentThread()) {
            try {
                currentThread.join(shutdownTimeoutMs);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                LOGGER.warn("Interrupted while waiting for monitor receiver shutdown");
            }
        }
        running.set(false);
        LOGGER.info("Monitor multicast receiver shutdown completed group={} port={}", group, port);
    }

    private void receiveLoop() {
        byte[] buffer = new byte[maxPacketBytes + 1];
        DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
        try {
            while (!shutdownRequested.get()) {
                packet.setLength(buffer.length);
                try {
                    transport.receive(packet);
                    handlePacket(packet);
                } catch (SocketTimeoutException e) {
                    // Normal wake-up for responsive shutdown.
                } catch (SocketException e) {
                    if (shutdownRequested.get() || transport.isClosed()) {
                        break;
                    }
                    handleUnexpectedFailure(e);
                    break;
                } catch (IOException | RuntimeException e) {
                    if (shutdownRequested.get() || transport.isClosed()) {
                        break;
                    }
                    handleUnexpectedFailure(e);
                    break;
                }
            }
        } finally {
            running.set(false);
            notifyStoppedSafely();
        }
    }

    private void handlePacket(DatagramPacket packet) {
        int byteLength = packet.getLength();
        LOGGER.debug("Monitor datagram received bytes={} source={}",
                byteLength,
                packet.getSocketAddress());
        if (byteLength == 0) {
            notifyMalformedSafely(byteLength, new IllegalArgumentException("Empty datagram"));
            LOGGER.warn("Malformed approved notification datagram received bytes=0 reason=empty");
            return;
        }
        if (byteLength > maxPacketBytes) {
            notifyMalformedSafely(byteLength, new IllegalArgumentException("Datagram exceeds configured maximum"));
            LOGGER.warn("Oversized approved notification datagram received bytes={} maxBytes={}",
                    byteLength,
                    maxPacketBytes);
            return;
        }
        byte[] payload = Arrays.copyOfRange(packet.getData(), packet.getOffset(), packet.getOffset() + byteLength);
        try {
            ApprovedInvoiceNotification notification = codec.deserialize(payload);
            Instant receivedAt = Instant.now(clock);
            LOGGER.info("Approved notification received invoiceId={} status={} totalBAM={}",
                    notification.getInvoiceId(),
                    notification.getStatus(),
                    notification.getTotalBam().toPlainString());
            notifyNotificationSafely(notification, receivedAt);
        } catch (ApprovedInvoiceNotificationJsonException | RuntimeException e) {
            LOGGER.warn("Malformed approved notification datagram received bytes={}", byteLength, e);
            notifyMalformedSafely(byteLength, e);
        }
    }

    private NetworkInterface resolveNetworkInterface() throws IOException, MonitorReceiverException {
        if (networkInterfaceName.isEmpty()) {
            LOGGER.warn("No multicast network interface configured; using operating system default");
            return null;
        }
        NetworkInterface selected = NetworkInterface.getByName(networkInterfaceName.get());
        if (selected == null) {
            throw new MonitorReceiverException(
                    "Configured multicast network interface not found name=" + networkInterfaceName.get());
        }
        if (!selected.isUp()) {
            throw new MonitorReceiverException(
                    "Configured multicast network interface is not up name=" + selected.getName());
        }
        if (!selected.supportsMulticast()) {
            throw new MonitorReceiverException(
                    "Configured network interface does not support multicast name=" + selected.getName());
        }
        LOGGER.debug("Monitor multicast network interface selected name={}", selected.getName());
        return selected;
    }

    private void handleUnexpectedFailure(Throwable throwable) {
        LOGGER.error("Unexpected monitor multicast receiver failure group={} port={}", group, port, throwable);
        notifyFailureSafely(throwable);
    }

    private void notifyNotificationSafely(ApprovedInvoiceNotification notification, Instant receivedAt) {
        try {
            listener.onNotification(notification, receivedAt);
        } catch (RuntimeException e) {
            LOGGER.warn("Monitor notification listener failure invoiceId={}", notification.getInvoiceId(), e);
        }
    }

    private void notifyMalformedSafely(int byteLength, Throwable cause) {
        try {
            listener.onMalformedDatagram(byteLength, cause);
        } catch (RuntimeException e) {
            LOGGER.warn("Monitor malformed listener failure bytes={}", byteLength, e);
        }
    }

    private void notifyFailureSafely(Throwable cause) {
        try {
            listener.onReceiverFailure(cause);
        } catch (RuntimeException e) {
            LOGGER.warn("Monitor receiver failure listener failure", e);
        }
    }

    private void notifyStoppedSafely() {
        try {
            listener.onReceiverStopped();
        } catch (RuntimeException e) {
            LOGGER.warn("Monitor receiver stopped listener failure", e);
        }
    }

    private void cleanupPartialResources() {
        MulticastTransport current = transport;
        if (current != null) {
            try {
                current.close();
            } catch (RuntimeException e) {
                LOGGER.warn("Monitor partial receiver cleanup failure", e);
            }
        }
        transport = null;
    }

    private static int requirePositive(int value, String name) {
        if (value <= 0) {
            throw new IllegalArgumentException(name + " must be greater than zero");
        }
        return value;
    }

    private static int requireRange(int value, String name, int minimum, int maximum) {
        if (value < minimum || value > maximum) {
            throw new IllegalArgumentException(name + " must be between " + minimum + " and " + maximum);
        }
        return value;
    }

    private static String requireNotBlank(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value.trim();
    }

    interface MulticastTransport extends AutoCloseable {
        void join(InetAddress group, int port, NetworkInterface networkInterface) throws IOException;

        void leave(InetAddress group, int port, NetworkInterface networkInterface) throws IOException;

        void receive(DatagramPacket packet) throws IOException;

        boolean isClosed();

        @Override
        void close();
    }

    @FunctionalInterface
    interface MulticastTransportFactory {
        MulticastTransport create(int port, int socketTimeoutMs, int receiveBufferBytes) throws IOException;
    }

    static final class MulticastSocketTransport implements MulticastTransport {
        private final java.net.MulticastSocket socket;

        MulticastSocketTransport(int port, int socketTimeoutMs, int receiveBufferBytes) throws IOException {
            this.socket = new java.net.MulticastSocket(null);
            this.socket.setReuseAddress(true);
            this.socket.bind(new InetSocketAddress(port));
            this.socket.setSoTimeout(socketTimeoutMs);
            this.socket.setReceiveBufferSize(receiveBufferBytes);
        }

        @Override
        public void join(InetAddress group, int port, NetworkInterface networkInterface) throws IOException {
            if (networkInterface == null) {
                socket.joinGroup(group);
            } else {
                socket.joinGroup(new InetSocketAddress(group, port), networkInterface);
            }
        }

        @Override
        public void leave(InetAddress group, int port, NetworkInterface networkInterface) throws IOException {
            if (group == null) {
                return;
            }
            if (networkInterface == null) {
                socket.leaveGroup(group);
            } else {
                socket.leaveGroup(new InetSocketAddress(group, port), networkInterface);
            }
        }

        @Override
        public void receive(DatagramPacket packet) throws IOException {
            socket.receive(packet);
        }

        @Override
        public boolean isClosed() {
            return socket.isClosed();
        }

        @Override
        public void close() {
            socket.close();
            try {
                TimeUnit.MILLISECONDS.sleep(1L);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }
}
