package org.unibl.etf.invoice.parser.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ParserConfigTest {
    private static final String VALIDATOR_RMI_HOST_KEY = "validator.rmi.host";
    private static final String VALIDATOR_RMI_PORT_KEY = "validator.rmi.port";
    private static final String VALIDATOR_RMI_SERVICE_NAME_KEY = "validator.rmi.service.name";
    private static final String PARSER_TCP_BIND_HOST_KEY = "parser.tcp.bind.host";
    private static final String PARSER_TCP_PORT_KEY = "parser.tcp.port";
    private static final String PARSER_TCP_WORKER_THREADS_KEY = "parser.tcp.worker.threads";
    private static final String PARSER_TCP_QUEUE_CAPACITY_KEY = "parser.tcp.queue.capacity";
    private static final String PARSER_TCP_SOCKET_READ_TIMEOUT_MS_KEY = "parser.tcp.socket.read.timeout.ms";
    private static final String PARSER_TCP_MAX_FILENAME_BYTES_KEY = "parser.tcp.max.filename.bytes";
    private static final String PARSER_TCP_MAX_XML_BYTES_KEY = "parser.tcp.max.xml.bytes";

    private String previousHost;
    private String previousPort;
    private String previousServiceName;
    private String previousTcpBindHost;
    private String previousTcpPort;
    private String previousTcpWorkerThreads;
    private String previousTcpQueueCapacity;
    private String previousTcpSocketReadTimeoutMs;
    private String previousTcpMaxFilenameBytes;
    private String previousTcpMaxXmlBytes;

    @BeforeEach
    void saveSystemProperties() {
        previousHost = System.getProperty(VALIDATOR_RMI_HOST_KEY);
        previousPort = System.getProperty(VALIDATOR_RMI_PORT_KEY);
        previousServiceName = System.getProperty(VALIDATOR_RMI_SERVICE_NAME_KEY);
        previousTcpBindHost = System.getProperty(PARSER_TCP_BIND_HOST_KEY);
        previousTcpPort = System.getProperty(PARSER_TCP_PORT_KEY);
        previousTcpWorkerThreads = System.getProperty(PARSER_TCP_WORKER_THREADS_KEY);
        previousTcpQueueCapacity = System.getProperty(PARSER_TCP_QUEUE_CAPACITY_KEY);
        previousTcpSocketReadTimeoutMs = System.getProperty(PARSER_TCP_SOCKET_READ_TIMEOUT_MS_KEY);
        previousTcpMaxFilenameBytes = System.getProperty(PARSER_TCP_MAX_FILENAME_BYTES_KEY);
        previousTcpMaxXmlBytes = System.getProperty(PARSER_TCP_MAX_XML_BYTES_KEY);
        clearManagedSystemProperties();
    }

    @AfterEach
    void restoreSystemProperties() {
        restoreSystemProperty(VALIDATOR_RMI_HOST_KEY, previousHost);
        restoreSystemProperty(VALIDATOR_RMI_PORT_KEY, previousPort);
        restoreSystemProperty(VALIDATOR_RMI_SERVICE_NAME_KEY, previousServiceName);
        restoreSystemProperty(PARSER_TCP_BIND_HOST_KEY, previousTcpBindHost);
        restoreSystemProperty(PARSER_TCP_PORT_KEY, previousTcpPort);
        restoreSystemProperty(PARSER_TCP_WORKER_THREADS_KEY, previousTcpWorkerThreads);
        restoreSystemProperty(PARSER_TCP_QUEUE_CAPACITY_KEY, previousTcpQueueCapacity);
        restoreSystemProperty(PARSER_TCP_SOCKET_READ_TIMEOUT_MS_KEY, previousTcpSocketReadTimeoutMs);
        restoreSystemProperty(PARSER_TCP_MAX_FILENAME_BYTES_KEY, previousTcpMaxFilenameBytes);
        restoreSystemProperty(PARSER_TCP_MAX_XML_BYTES_KEY, previousTcpMaxXmlBytes);
    }

    @Test
    void loadsDefaultValues() {
        ParserConfig config = new ParserConfig();

        assertEquals("127.0.0.1", config.getValidatorRmiHost());
        assertEquals(1099, config.getValidatorRmiPort());
        assertEquals("InvoiceValidationService", config.getValidatorRmiServiceName());
        assertEquals("127.0.0.1", config.getParserTcpBindHost());
        assertEquals(5000, config.getParserTcpPort());
        assertEquals(8, config.getParserTcpWorkerThreads());
        assertEquals(200, config.getParserTcpQueueCapacity());
        assertEquals(10000, config.getParserTcpSocketReadTimeoutMs());
        assertEquals(1024, config.getParserTcpMaxFilenameBytes());
        assertEquals(10485760, config.getParserTcpMaxXmlBytes());
    }

    @Test
    void systemPropertiesOverrideDefaults() {
        System.setProperty(VALIDATOR_RMI_HOST_KEY, "localhost");
        System.setProperty(VALIDATOR_RMI_PORT_KEY, "2099");
        System.setProperty(VALIDATOR_RMI_SERVICE_NAME_KEY, "CustomValidator");
        System.setProperty(PARSER_TCP_BIND_HOST_KEY, "0.0.0.0");
        System.setProperty(PARSER_TCP_PORT_KEY, "6000");
        System.setProperty(PARSER_TCP_WORKER_THREADS_KEY, "4");
        System.setProperty(PARSER_TCP_QUEUE_CAPACITY_KEY, "50");
        System.setProperty(PARSER_TCP_SOCKET_READ_TIMEOUT_MS_KEY, "2500");
        System.setProperty(PARSER_TCP_MAX_FILENAME_BYTES_KEY, "256");
        System.setProperty(PARSER_TCP_MAX_XML_BYTES_KEY, "4096");

        ParserConfig config = new ParserConfig();

        assertEquals("localhost", config.getValidatorRmiHost());
        assertEquals(2099, config.getValidatorRmiPort());
        assertEquals("CustomValidator", config.getValidatorRmiServiceName());
        assertEquals("0.0.0.0", config.getParserTcpBindHost());
        assertEquals(6000, config.getParserTcpPort());
        assertEquals(4, config.getParserTcpWorkerThreads());
        assertEquals(50, config.getParserTcpQueueCapacity());
        assertEquals(2500, config.getParserTcpSocketReadTimeoutMs());
        assertEquals(256, config.getParserTcpMaxFilenameBytes());
        assertEquals(4096, config.getParserTcpMaxXmlBytes());
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "65536", "not-a-number"})
    void invalidPortsAreRejected(String port) {
        System.setProperty(VALIDATOR_RMI_PORT_KEY, port);

        assertThrows(RuntimeException.class, ParserConfig::new);
    }

    @Test
    void blankHostIsRejected() {
        System.setProperty(VALIDATOR_RMI_HOST_KEY, "   ");

        assertThrows(IllegalArgumentException.class, ParserConfig::new);
    }

    @Test
    void blankServiceNameIsRejected() {
        System.setProperty(VALIDATOR_RMI_SERVICE_NAME_KEY, "   ");

        assertThrows(IllegalArgumentException.class, ParserConfig::new);
    }

    @Test
    void invalidTcpPortIsRejected() {
        System.setProperty(PARSER_TCP_PORT_KEY, "0");

        assertThrows(IllegalArgumentException.class, ParserConfig::new);
    }

    @Test
    void blankTcpBindHostIsRejected() {
        System.setProperty(PARSER_TCP_BIND_HOST_KEY, "   ");

        assertThrows(IllegalArgumentException.class, ParserConfig::new);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "not-a-number"})
    void invalidTcpWorkerThreadsAreRejected(String value) {
        System.setProperty(PARSER_TCP_WORKER_THREADS_KEY, value);

        assertThrows(IllegalArgumentException.class, ParserConfig::new);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "not-a-number"})
    void invalidTcpQueueCapacityIsRejected(String value) {
        System.setProperty(PARSER_TCP_QUEUE_CAPACITY_KEY, value);

        assertThrows(IllegalArgumentException.class, ParserConfig::new);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "not-a-number"})
    void invalidTcpReadTimeoutIsRejected(String value) {
        System.setProperty(PARSER_TCP_SOCKET_READ_TIMEOUT_MS_KEY, value);

        assertThrows(IllegalArgumentException.class, ParserConfig::new);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "not-a-number"})
    void invalidTcpMaxFilenameBytesIsRejected(String value) {
        System.setProperty(PARSER_TCP_MAX_FILENAME_BYTES_KEY, value);

        assertThrows(IllegalArgumentException.class, ParserConfig::new);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "not-a-number"})
    void invalidTcpMaxXmlBytesIsRejected(String value) {
        System.setProperty(PARSER_TCP_MAX_XML_BYTES_KEY, value);

        assertThrows(IllegalArgumentException.class, ParserConfig::new);
    }

    private static void clearManagedSystemProperties() {
        System.clearProperty(VALIDATOR_RMI_HOST_KEY);
        System.clearProperty(VALIDATOR_RMI_PORT_KEY);
        System.clearProperty(VALIDATOR_RMI_SERVICE_NAME_KEY);
        System.clearProperty(PARSER_TCP_BIND_HOST_KEY);
        System.clearProperty(PARSER_TCP_PORT_KEY);
        System.clearProperty(PARSER_TCP_WORKER_THREADS_KEY);
        System.clearProperty(PARSER_TCP_QUEUE_CAPACITY_KEY);
        System.clearProperty(PARSER_TCP_SOCKET_READ_TIMEOUT_MS_KEY);
        System.clearProperty(PARSER_TCP_MAX_FILENAME_BYTES_KEY);
        System.clearProperty(PARSER_TCP_MAX_XML_BYTES_KEY);
    }

    private static void restoreSystemProperty(String key, String value) {
        if (value == null) {
            System.clearProperty(key);
        } else {
            System.setProperty(key, value);
        }
    }
}
