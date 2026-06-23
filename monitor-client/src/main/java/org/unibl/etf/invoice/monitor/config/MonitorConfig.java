package org.unibl.etf.invoice.monitor.config;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Optional;
import java.util.Properties;

public final class MonitorConfig {
    private static final String CONFIG_RESOURCE = "monitor.properties";
    private static final String MULTICAST_GROUP_KEY = "multicast.group";
    private static final String MULTICAST_PORT_KEY = "multicast.port";
    private static final String MULTICAST_NETWORK_INTERFACE_KEY = "multicast.network.interface";
    private static final String MULTICAST_SOCKET_TIMEOUT_MS_KEY = "multicast.socket.timeout.ms";
    private static final String MULTICAST_RECEIVE_BUFFER_BYTES_KEY = "multicast.receive.buffer.bytes";
    private static final String MULTICAST_MAX_PACKET_BYTES_KEY = "multicast.max.packet.bytes";
    private static final String MONITOR_MAX_ROWS_KEY = "monitor.max.rows";
    private static final String MONITOR_DUPLICATE_CACHE_CAPACITY_KEY = "monitor.duplicate.cache.capacity";
    private static final String MONITOR_SHUTDOWN_TIMEOUT_MS_KEY = "monitor.shutdown.timeout.ms";
    private static final int MAX_UDP_PAYLOAD_BYTES = 65507;
    private static final int MAX_ROWS_LIMIT = 100000;
    private static final int MAX_DUPLICATE_CACHE_LIMIT = 1_000_000;

    private final String multicastGroup;
    private final int multicastPort;
    private final Optional<String> multicastNetworkInterface;
    private final int multicastSocketTimeoutMs;
    private final int multicastReceiveBufferBytes;
    private final int multicastMaxPacketBytes;
    private final int maxRows;
    private final int duplicateCacheCapacity;
    private final int shutdownTimeoutMs;

    public MonitorConfig() {
        Properties properties = loadProperties();
        this.multicastGroup = parseMulticastLiteral(valueFor(properties, MULTICAST_GROUP_KEY));
        this.multicastPort = parseRangeInt(valueFor(properties, MULTICAST_PORT_KEY),
                MULTICAST_PORT_KEY,
                1,
                65535);
        this.multicastNetworkInterface = optionalTrimmed(valueFor(properties, MULTICAST_NETWORK_INTERFACE_KEY));
        this.multicastSocketTimeoutMs = parsePositiveInt(
                valueFor(properties, MULTICAST_SOCKET_TIMEOUT_MS_KEY),
                MULTICAST_SOCKET_TIMEOUT_MS_KEY);
        this.multicastMaxPacketBytes = parseRangeInt(
                valueFor(properties, MULTICAST_MAX_PACKET_BYTES_KEY),
                MULTICAST_MAX_PACKET_BYTES_KEY,
                1,
                MAX_UDP_PAYLOAD_BYTES);
        this.multicastReceiveBufferBytes = parsePositiveInt(
                valueFor(properties, MULTICAST_RECEIVE_BUFFER_BYTES_KEY),
                MULTICAST_RECEIVE_BUFFER_BYTES_KEY);
        if (multicastReceiveBufferBytes < multicastMaxPacketBytes) {
            throw new IllegalArgumentException(MULTICAST_RECEIVE_BUFFER_BYTES_KEY
                    + " must be greater than or equal to " + MULTICAST_MAX_PACKET_BYTES_KEY);
        }
        this.maxRows = parseRangeInt(valueFor(properties, MONITOR_MAX_ROWS_KEY),
                MONITOR_MAX_ROWS_KEY,
                1,
                MAX_ROWS_LIMIT);
        this.duplicateCacheCapacity = parseRangeInt(
                valueFor(properties, MONITOR_DUPLICATE_CACHE_CAPACITY_KEY),
                MONITOR_DUPLICATE_CACHE_CAPACITY_KEY,
                1,
                MAX_DUPLICATE_CACHE_LIMIT);
        this.shutdownTimeoutMs = parsePositiveInt(
                valueFor(properties, MONITOR_SHUTDOWN_TIMEOUT_MS_KEY),
                MONITOR_SHUTDOWN_TIMEOUT_MS_KEY);
    }

    public String getMulticastGroup() {
        return multicastGroup;
    }

    public int getMulticastPort() {
        return multicastPort;
    }

    public Optional<String> getMulticastNetworkInterface() {
        return multicastNetworkInterface;
    }

    public int getMulticastSocketTimeoutMs() {
        return multicastSocketTimeoutMs;
    }

    public int getMulticastReceiveBufferBytes() {
        return multicastReceiveBufferBytes;
    }

    public int getMulticastMaxPacketBytes() {
        return multicastMaxPacketBytes;
    }

    public int getMaxRows() {
        return maxRows;
    }

    public int getDuplicateCacheCapacity() {
        return duplicateCacheCapacity;
    }

    public int getShutdownTimeoutMs() {
        return shutdownTimeoutMs;
    }

    public String endpointDescription() {
        return multicastGroup + ":" + multicastPort;
    }

    private static Properties loadProperties() {
        Properties properties = new Properties();
        try (InputStream input = MonitorConfig.class.getClassLoader().getResourceAsStream(CONFIG_RESOURCE)) {
            if (input == null) {
                throw new IllegalStateException("Missing required configuration resource " + CONFIG_RESOURCE);
            }
            properties.load(input);
            return properties;
        } catch (IOException e) {
            throw new IllegalStateException("Could not load configuration resource " + CONFIG_RESOURCE, e);
        }
    }

    private static String valueFor(Properties properties, String key) {
        String override = System.getProperty(key);
        if (override != null) {
            return override;
        }
        String value = properties.getProperty(key);
        if (value == null) {
            throw new IllegalArgumentException("Missing required property " + key);
        }
        return value;
    }

    private static String parseMulticastLiteral(String value) {
        String group = requireNotBlank(value, MULTICAST_GROUP_KEY);
        if (!isLiteralIpAddress(group)) {
            throw new IllegalArgumentException(MULTICAST_GROUP_KEY + " must be a literal IP address");
        }
        try {
            InetAddress address = InetAddress.getByName(group);
            if (!address.isMulticastAddress()) {
                throw new IllegalArgumentException(MULTICAST_GROUP_KEY + " must be a multicast address");
            }
            return address.getHostAddress();
        } catch (UnknownHostException e) {
            throw new IllegalArgumentException(MULTICAST_GROUP_KEY + " must be a valid literal IP address", e);
        }
    }

    private static boolean isLiteralIpAddress(String value) {
        if (value.matches("\\d{1,3}(\\.\\d{1,3}){3}")) {
            return true;
        }
        return value.indexOf(':') >= 0 && value.matches("[0-9a-fA-F:.]+");
    }

    private static int parsePositiveInt(String value, String key) {
        return parseRangeInt(value, key, 1, Integer.MAX_VALUE);
    }

    private static int parseRangeInt(String value, String key, int minimum, int maximum) {
        String trimmed = requireNotBlank(value, key);
        try {
            int parsed = Integer.parseInt(trimmed);
            if (parsed < minimum || parsed > maximum) {
                throw new IllegalArgumentException(key + " must be between " + minimum + " and " + maximum);
            }
            return parsed;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(key + " must be an integer", e);
        }
    }

    private static Optional<String> optionalTrimmed(String value) {
        if (value == null) {
            return Optional.empty();
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? Optional.empty() : Optional.of(trimmed);
    }

    private static String requireNotBlank(String value, String key) {
        if (value == null) {
            throw new IllegalArgumentException(key + " must not be null");
        }
        String trimmed = value.trim();
        if (trimmed.isBlank()) {
            throw new IllegalArgumentException(key + " must not be blank");
        }
        return trimmed;
    }

    @Override
    public String toString() {
        return "MonitorConfig{"
                + "multicastGroup='" + multicastGroup + '\''
                + ", multicastPort=" + multicastPort
                + ", multicastNetworkInterfacePresent=" + multicastNetworkInterface.isPresent()
                + ", multicastSocketTimeoutMs=" + multicastSocketTimeoutMs
                + ", multicastReceiveBufferBytes=" + multicastReceiveBufferBytes
                + ", multicastMaxPacketBytes=" + multicastMaxPacketBytes
                + ", maxRows=" + maxRows
                + ", duplicateCacheCapacity=" + duplicateCacheCapacity
                + ", shutdownTimeoutMs=" + shutdownTimeoutMs
                + '}';
    }
}
