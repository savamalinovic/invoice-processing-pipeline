package org.unibl.etf.invoice.monitor.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class MonitorConfigTest {
    private static final String MULTICAST_GROUP_KEY = "multicast.group";
    private static final String MULTICAST_PORT_KEY = "multicast.port";
    private static final String MULTICAST_NETWORK_INTERFACE_KEY = "multicast.network.interface";
    private static final String MULTICAST_SOCKET_TIMEOUT_MS_KEY = "multicast.socket.timeout.ms";
    private static final String MULTICAST_RECEIVE_BUFFER_BYTES_KEY = "multicast.receive.buffer.bytes";
    private static final String MULTICAST_MAX_PACKET_BYTES_KEY = "multicast.max.packet.bytes";
    private static final String MONITOR_MAX_ROWS_KEY = "monitor.max.rows";
    private static final String MONITOR_DUPLICATE_CACHE_CAPACITY_KEY = "monitor.duplicate.cache.capacity";
    private static final String MONITOR_SHUTDOWN_TIMEOUT_MS_KEY = "monitor.shutdown.timeout.ms";

    @AfterEach
    void clearProperties() {
        System.clearProperty(MULTICAST_GROUP_KEY);
        System.clearProperty(MULTICAST_PORT_KEY);
        System.clearProperty(MULTICAST_NETWORK_INTERFACE_KEY);
        System.clearProperty(MULTICAST_SOCKET_TIMEOUT_MS_KEY);
        System.clearProperty(MULTICAST_RECEIVE_BUFFER_BYTES_KEY);
        System.clearProperty(MULTICAST_MAX_PACKET_BYTES_KEY);
        System.clearProperty(MONITOR_MAX_ROWS_KEY);
        System.clearProperty(MONITOR_DUPLICATE_CACHE_CAPACITY_KEY);
        System.clearProperty(MONITOR_SHUTDOWN_TIMEOUT_MS_KEY);
    }

    @Test
    void loadsDefaults() {
        MonitorConfig config = new MonitorConfig();

        assertEquals("239.0.0.1", config.getMulticastGroup());
        assertEquals(4446, config.getMulticastPort());
        assertFalse(config.getMulticastNetworkInterface().isPresent());
        assertEquals(1000, config.getMulticastSocketTimeoutMs());
        assertEquals(65536, config.getMulticastReceiveBufferBytes());
        assertEquals(8192, config.getMulticastMaxPacketBytes());
        assertEquals(1000, config.getMaxRows());
        assertEquals(5000, config.getDuplicateCacheCapacity());
        assertEquals(5000, config.getShutdownTimeoutMs());
        assertEquals("239.0.0.1:4446", config.endpointDescription());
    }

    @Test
    void systemPropertiesOverrideFileValuesAndInterfaceIsTrimmed() {
        System.setProperty(MULTICAST_GROUP_KEY, "239.0.0.2");
        System.setProperty(MULTICAST_PORT_KEY, "4447");
        System.setProperty(MULTICAST_NETWORK_INTERFACE_KEY, " lo ");
        System.setProperty(MULTICAST_SOCKET_TIMEOUT_MS_KEY, "25");
        System.setProperty(MULTICAST_RECEIVE_BUFFER_BYTES_KEY, "128");
        System.setProperty(MULTICAST_MAX_PACKET_BYTES_KEY, "64");
        System.setProperty(MONITOR_MAX_ROWS_KEY, "12");
        System.setProperty(MONITOR_DUPLICATE_CACHE_CAPACITY_KEY, "13");
        System.setProperty(MONITOR_SHUTDOWN_TIMEOUT_MS_KEY, "14");

        MonitorConfig config = new MonitorConfig();

        assertEquals("239.0.0.2", config.getMulticastGroup());
        assertEquals(4447, config.getMulticastPort());
        assertEquals("lo", config.getMulticastNetworkInterface().orElseThrow());
        assertEquals(25, config.getMulticastSocketTimeoutMs());
        assertEquals(128, config.getMulticastReceiveBufferBytes());
        assertEquals(64, config.getMulticastMaxPacketBytes());
        assertEquals(12, config.getMaxRows());
        assertEquals(13, config.getDuplicateCacheCapacity());
        assertEquals(14, config.getShutdownTimeoutMs());
    }

    @Test
    void validMulticastLiteralIsAccepted() {
        System.setProperty(MULTICAST_GROUP_KEY, "239.255.0.1");

        assertEquals("239.255.0.1", new MonitorConfig().getMulticastGroup());
    }

    @Test
    void invalidMulticastValuesAreRejected() {
        System.setProperty(MULTICAST_GROUP_KEY, "127.0.0.1");
        assertThrows(IllegalArgumentException.class, MonitorConfig::new);

        System.setProperty(MULTICAST_GROUP_KEY, "example.test");
        assertThrows(IllegalArgumentException.class, MonitorConfig::new);
    }

    @Test
    void invalidNumericValuesAreRejected() {
        System.setProperty(MULTICAST_PORT_KEY, "0");
        assertThrows(IllegalArgumentException.class, MonitorConfig::new);

        System.clearProperty(MULTICAST_PORT_KEY);
        System.setProperty(MULTICAST_SOCKET_TIMEOUT_MS_KEY, "0");
        assertThrows(IllegalArgumentException.class, MonitorConfig::new);

        System.clearProperty(MULTICAST_SOCKET_TIMEOUT_MS_KEY);
        System.setProperty(MULTICAST_RECEIVE_BUFFER_BYTES_KEY, "0");
        assertThrows(IllegalArgumentException.class, MonitorConfig::new);

        System.clearProperty(MULTICAST_RECEIVE_BUFFER_BYTES_KEY);
        System.setProperty(MULTICAST_MAX_PACKET_BYTES_KEY, "65508");
        assertThrows(IllegalArgumentException.class, MonitorConfig::new);

        System.clearProperty(MULTICAST_MAX_PACKET_BYTES_KEY);
        System.setProperty(MONITOR_MAX_ROWS_KEY, "0");
        assertThrows(IllegalArgumentException.class, MonitorConfig::new);

        System.setProperty(MONITOR_MAX_ROWS_KEY, "100001");
        assertThrows(IllegalArgumentException.class, MonitorConfig::new);

        System.clearProperty(MONITOR_MAX_ROWS_KEY);
        System.setProperty(MONITOR_DUPLICATE_CACHE_CAPACITY_KEY, "0");
        assertThrows(IllegalArgumentException.class, MonitorConfig::new);

        System.clearProperty(MONITOR_DUPLICATE_CACHE_CAPACITY_KEY);
        System.setProperty(MONITOR_SHUTDOWN_TIMEOUT_MS_KEY, "0");
        assertThrows(IllegalArgumentException.class, MonitorConfig::new);
    }

    @Test
    void receiveBufferMustCoverConfiguredPacketLimitAndBlankInterfaceIsAccepted() {
        System.setProperty(MULTICAST_RECEIVE_BUFFER_BYTES_KEY, "7");
        System.setProperty(MULTICAST_MAX_PACKET_BYTES_KEY, "8");
        assertThrows(IllegalArgumentException.class, MonitorConfig::new);

        System.setProperty(MULTICAST_RECEIVE_BUFFER_BYTES_KEY, "8");
        System.setProperty(MULTICAST_NETWORK_INTERFACE_KEY, " ");
        assertFalse(new MonitorConfig().getMulticastNetworkInterface().isPresent());
    }

    @Test
    void toStringIsSafe() {
        System.setProperty(MULTICAST_NETWORK_INTERFACE_KEY, "lo");

        String text = new MonitorConfig().toString();

        assertTrue(text.contains("multicastNetworkInterfacePresent=true"));
        assertFalse(text.contains("password"));
        assertFalse(text.contains("credentials"));
    }
}
