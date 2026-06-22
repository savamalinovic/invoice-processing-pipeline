package org.unibl.etf.invoice.watcher.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class WatcherConfigTest {
    private static final String PARSER_TCP_HOST_KEY = "parser.tcp.host";
    private static final String PARSER_TCP_PORT_KEY = "parser.tcp.port";
    private static final String PARSER_TCP_CONNECT_TIMEOUT_MS_KEY = "parser.tcp.connect.timeout.ms";
    private static final String PARSER_TCP_READ_TIMEOUT_MS_KEY = "parser.tcp.read.timeout.ms";
    private static final String PARSER_TCP_MAX_FILENAME_BYTES_KEY = "parser.tcp.max.filename.bytes";
    private static final String PARSER_TCP_MAX_XML_BYTES_KEY = "parser.tcp.max.xml.bytes";
    private static final String[] CONFIG_KEYS = {
            PARSER_TCP_HOST_KEY,
            PARSER_TCP_PORT_KEY,
            PARSER_TCP_CONNECT_TIMEOUT_MS_KEY,
            PARSER_TCP_READ_TIMEOUT_MS_KEY,
            PARSER_TCP_MAX_FILENAME_BYTES_KEY,
            PARSER_TCP_MAX_XML_BYTES_KEY
    };

    private final Map<String, String> originalSystemProperties = new HashMap<>();

    @BeforeEach
    void rememberSystemProperties() {
        originalSystemProperties.clear();
        for (String key : CONFIG_KEYS) {
            originalSystemProperties.put(key, System.getProperty(key));
            System.clearProperty(key);
        }
    }

    @AfterEach
    void restoreSystemProperties() {
        for (String key : CONFIG_KEYS) {
            String originalValue = originalSystemProperties.get(key);
            if (originalValue == null) {
                System.clearProperty(key);
            } else {
                System.setProperty(key, originalValue);
            }
        }
    }

    @Test
    void loadsDefaultValues() {
        WatcherConfig config = new WatcherConfig();

        assertEquals("127.0.0.1", config.getParserTcpHost());
        assertEquals(5000, config.getParserTcpPort());
        assertEquals(5000, config.getParserTcpConnectTimeoutMs());
        assertEquals(10000, config.getParserTcpReadTimeoutMs());
        assertEquals(1024, config.getParserTcpMaxFilenameBytes());
        assertEquals(10485760, config.getParserTcpMaxXmlBytes());
    }

    @Test
    void systemPropertiesOverrideFileValues() {
        System.setProperty(PARSER_TCP_HOST_KEY, "localhost");
        System.setProperty(PARSER_TCP_PORT_KEY, "6000");
        System.setProperty(PARSER_TCP_CONNECT_TIMEOUT_MS_KEY, "111");
        System.setProperty(PARSER_TCP_READ_TIMEOUT_MS_KEY, "222");
        System.setProperty(PARSER_TCP_MAX_FILENAME_BYTES_KEY, "333");
        System.setProperty(PARSER_TCP_MAX_XML_BYTES_KEY, "444");

        WatcherConfig config = new WatcherConfig();

        assertEquals("localhost", config.getParserTcpHost());
        assertEquals(6000, config.getParserTcpPort());
        assertEquals(111, config.getParserTcpConnectTimeoutMs());
        assertEquals(222, config.getParserTcpReadTimeoutMs());
        assertEquals(333, config.getParserTcpMaxFilenameBytes());
        assertEquals(444, config.getParserTcpMaxXmlBytes());
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "65536", "-1", "not-a-port"})
    void invalidPortIsRejected(String port) {
        System.setProperty(PARSER_TCP_PORT_KEY, port);

        assertThrows(IllegalArgumentException.class, WatcherConfig::new);
    }

    @Test
    void blankHostIsRejected() {
        System.setProperty(PARSER_TCP_HOST_KEY, "   ");

        assertThrows(IllegalArgumentException.class, WatcherConfig::new);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1"})
    void zeroOrNegativeConnectTimeoutIsRejected(String timeout) {
        System.setProperty(PARSER_TCP_CONNECT_TIMEOUT_MS_KEY, timeout);

        assertThrows(IllegalArgumentException.class, WatcherConfig::new);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1"})
    void zeroOrNegativeReadTimeoutIsRejected(String timeout) {
        System.setProperty(PARSER_TCP_READ_TIMEOUT_MS_KEY, timeout);

        assertThrows(IllegalArgumentException.class, WatcherConfig::new);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1"})
    void zeroOrNegativeFilenameLimitIsRejected(String limit) {
        System.setProperty(PARSER_TCP_MAX_FILENAME_BYTES_KEY, limit);

        assertThrows(IllegalArgumentException.class, WatcherConfig::new);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1"})
    void zeroOrNegativeXmlLimitIsRejected(String limit) {
        System.setProperty(PARSER_TCP_MAX_XML_BYTES_KEY, limit);

        assertThrows(IllegalArgumentException.class, WatcherConfig::new);
    }
}
