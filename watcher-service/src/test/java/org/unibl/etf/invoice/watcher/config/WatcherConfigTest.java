package org.unibl.etf.invoice.watcher.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.nio.file.Path;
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
    private static final String WATCHER_INBOX_PATH_KEY = "watcher.inbox.path";
    private static final String WATCHER_PROCESSED_PATH_KEY = "watcher.processed.path";
    private static final String WATCHER_WORKER_THREADS_KEY = "watcher.worker.threads";
    private static final String WATCHER_QUEUE_CAPACITY_KEY = "watcher.queue.capacity";
    private static final String WATCHER_RECONCILIATION_INTERVAL_MS_KEY = "watcher.reconciliation.interval.ms";
    private static final String WATCHER_RETRY_DELAY_MS_KEY = "watcher.retry.delay.ms";
    private static final String WATCHER_FILE_STABILITY_CHECK_INTERVAL_MS_KEY =
            "watcher.file.stability.check.interval.ms";
    private static final String WATCHER_FILE_STABILITY_REQUIRED_CHECKS_KEY =
            "watcher.file.stability.required.checks";
    private static final String WATCHER_FILE_STABILITY_MAX_WAIT_MS_KEY =
            "watcher.file.stability.max.wait.ms";
    private static final String[] CONFIG_KEYS = {
            PARSER_TCP_HOST_KEY,
            PARSER_TCP_PORT_KEY,
            PARSER_TCP_CONNECT_TIMEOUT_MS_KEY,
            PARSER_TCP_READ_TIMEOUT_MS_KEY,
            PARSER_TCP_MAX_FILENAME_BYTES_KEY,
            PARSER_TCP_MAX_XML_BYTES_KEY,
            WATCHER_INBOX_PATH_KEY,
            WATCHER_PROCESSED_PATH_KEY,
            WATCHER_WORKER_THREADS_KEY,
            WATCHER_QUEUE_CAPACITY_KEY,
            WATCHER_RECONCILIATION_INTERVAL_MS_KEY,
            WATCHER_RETRY_DELAY_MS_KEY,
            WATCHER_FILE_STABILITY_CHECK_INTERVAL_MS_KEY,
            WATCHER_FILE_STABILITY_REQUIRED_CHECKS_KEY,
            WATCHER_FILE_STABILITY_MAX_WAIT_MS_KEY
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
        assertEquals(Path.of("/invoices/inbox"), config.getWatcherInboxPath());
        assertEquals(Path.of("/invoices/processed"), config.getWatcherProcessedPath());
        assertEquals(4, config.getWatcherWorkerThreads());
        assertEquals(200, config.getWatcherQueueCapacity());
        assertEquals(5000, config.getWatcherReconciliationIntervalMs());
        assertEquals(10000, config.getWatcherRetryDelayMs());
        assertEquals(250, config.getWatcherFileStabilityCheckIntervalMs());
        assertEquals(3, config.getWatcherFileStabilityRequiredChecks());
        assertEquals(15000, config.getWatcherFileStabilityMaxWaitMs());
    }

    @Test
    void systemPropertiesOverrideFileValues() {
        System.setProperty(PARSER_TCP_HOST_KEY, "localhost");
        System.setProperty(PARSER_TCP_PORT_KEY, "6000");
        System.setProperty(PARSER_TCP_CONNECT_TIMEOUT_MS_KEY, "111");
        System.setProperty(PARSER_TCP_READ_TIMEOUT_MS_KEY, "222");
        System.setProperty(PARSER_TCP_MAX_FILENAME_BYTES_KEY, "333");
        System.setProperty(PARSER_TCP_MAX_XML_BYTES_KEY, "444");
        System.setProperty(WATCHER_INBOX_PATH_KEY, "/tmp/inbox-override");
        System.setProperty(WATCHER_PROCESSED_PATH_KEY, "/tmp/processed-override");
        System.setProperty(WATCHER_WORKER_THREADS_KEY, "2");
        System.setProperty(WATCHER_QUEUE_CAPACITY_KEY, "3");
        System.setProperty(WATCHER_RECONCILIATION_INTERVAL_MS_KEY, "4");
        System.setProperty(WATCHER_RETRY_DELAY_MS_KEY, "0");
        System.setProperty(WATCHER_FILE_STABILITY_CHECK_INTERVAL_MS_KEY, "6");
        System.setProperty(WATCHER_FILE_STABILITY_REQUIRED_CHECKS_KEY, "7");
        System.setProperty(WATCHER_FILE_STABILITY_MAX_WAIT_MS_KEY, "8");

        WatcherConfig config = new WatcherConfig();

        assertEquals("localhost", config.getParserTcpHost());
        assertEquals(6000, config.getParserTcpPort());
        assertEquals(111, config.getParserTcpConnectTimeoutMs());
        assertEquals(222, config.getParserTcpReadTimeoutMs());
        assertEquals(333, config.getParserTcpMaxFilenameBytes());
        assertEquals(444, config.getParserTcpMaxXmlBytes());
        assertEquals(Path.of("/tmp/inbox-override"), config.getWatcherInboxPath());
        assertEquals(Path.of("/tmp/processed-override"), config.getWatcherProcessedPath());
        assertEquals(2, config.getWatcherWorkerThreads());
        assertEquals(3, config.getWatcherQueueCapacity());
        assertEquals(4, config.getWatcherReconciliationIntervalMs());
        assertEquals(0, config.getWatcherRetryDelayMs());
        assertEquals(6, config.getWatcherFileStabilityCheckIntervalMs());
        assertEquals(7, config.getWatcherFileStabilityRequiredChecks());
        assertEquals(8, config.getWatcherFileStabilityMaxWaitMs());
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

    @Test
    void blankInboxPathIsRejected() {
        System.setProperty(WATCHER_INBOX_PATH_KEY, "   ");

        assertThrows(IllegalArgumentException.class, WatcherConfig::new);
    }

    @Test
    void blankProcessedPathIsRejected() {
        System.setProperty(WATCHER_PROCESSED_PATH_KEY, "   ");

        assertThrows(IllegalArgumentException.class, WatcherConfig::new);
    }

    @Test
    void sameInboxAndProcessedPathIsRejected() {
        System.setProperty(WATCHER_INBOX_PATH_KEY, "/tmp/same-watcher-path");
        System.setProperty(WATCHER_PROCESSED_PATH_KEY, "/tmp/../tmp/same-watcher-path");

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

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1"})
    void zeroOrNegativeWorkerThreadsIsRejected(String value) {
        System.setProperty(WATCHER_WORKER_THREADS_KEY, value);

        assertThrows(IllegalArgumentException.class, WatcherConfig::new);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1"})
    void zeroOrNegativeQueueCapacityIsRejected(String value) {
        System.setProperty(WATCHER_QUEUE_CAPACITY_KEY, value);

        assertThrows(IllegalArgumentException.class, WatcherConfig::new);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1"})
    void zeroOrNegativeReconciliationIntervalIsRejected(String value) {
        System.setProperty(WATCHER_RECONCILIATION_INTERVAL_MS_KEY, value);

        assertThrows(IllegalArgumentException.class, WatcherConfig::new);
    }

    @Test
    void negativeRetryDelayIsRejected() {
        System.setProperty(WATCHER_RETRY_DELAY_MS_KEY, "-1");

        assertThrows(IllegalArgumentException.class, WatcherConfig::new);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1"})
    void zeroOrNegativeStabilityCheckIntervalIsRejected(String value) {
        System.setProperty(WATCHER_FILE_STABILITY_CHECK_INTERVAL_MS_KEY, value);

        assertThrows(IllegalArgumentException.class, WatcherConfig::new);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "1"})
    void stabilityRequiredChecksLessThanTwoIsRejected(String value) {
        System.setProperty(WATCHER_FILE_STABILITY_REQUIRED_CHECKS_KEY, value);

        assertThrows(IllegalArgumentException.class, WatcherConfig::new);
    }

    @Test
    void stabilityMaxWaitLessThanCheckIntervalIsRejected() {
        System.setProperty(WATCHER_FILE_STABILITY_CHECK_INTERVAL_MS_KEY, "100");
        System.setProperty(WATCHER_FILE_STABILITY_MAX_WAIT_MS_KEY, "99");

        assertThrows(IllegalArgumentException.class, WatcherConfig::new);
    }
}
