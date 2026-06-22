package org.unibl.etf.invoice.watcher.config;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.util.Properties;

public class WatcherConfig {
    private static final String CONFIG_RESOURCE = "watcher.properties";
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

    private final String parserTcpHost;
    private final int parserTcpPort;
    private final int parserTcpConnectTimeoutMs;
    private final int parserTcpReadTimeoutMs;
    private final int parserTcpMaxFilenameBytes;
    private final int parserTcpMaxXmlBytes;
    private final Path watcherInboxPath;
    private final Path watcherProcessedPath;
    private final int watcherWorkerThreads;
    private final int watcherQueueCapacity;
    private final long watcherReconciliationIntervalMs;
    private final long watcherRetryDelayMs;
    private final long watcherFileStabilityCheckIntervalMs;
    private final int watcherFileStabilityRequiredChecks;
    private final long watcherFileStabilityMaxWaitMs;

    public WatcherConfig() {
        Properties properties = loadProperties();
        this.parserTcpHost = requireNotBlank(valueFor(properties, PARSER_TCP_HOST_KEY), PARSER_TCP_HOST_KEY);
        this.parserTcpPort = parsePort(valueFor(properties, PARSER_TCP_PORT_KEY), PARSER_TCP_PORT_KEY);
        this.parserTcpConnectTimeoutMs = parsePositiveInt(
                valueFor(properties, PARSER_TCP_CONNECT_TIMEOUT_MS_KEY),
                PARSER_TCP_CONNECT_TIMEOUT_MS_KEY);
        this.parserTcpReadTimeoutMs = parsePositiveInt(
                valueFor(properties, PARSER_TCP_READ_TIMEOUT_MS_KEY),
                PARSER_TCP_READ_TIMEOUT_MS_KEY);
        this.parserTcpMaxFilenameBytes = parsePositiveInt(
                valueFor(properties, PARSER_TCP_MAX_FILENAME_BYTES_KEY),
                PARSER_TCP_MAX_FILENAME_BYTES_KEY);
        this.parserTcpMaxXmlBytes = parsePositiveInt(
                valueFor(properties, PARSER_TCP_MAX_XML_BYTES_KEY),
                PARSER_TCP_MAX_XML_BYTES_KEY);
        this.watcherInboxPath = parsePath(valueFor(properties, WATCHER_INBOX_PATH_KEY), WATCHER_INBOX_PATH_KEY);
        this.watcherProcessedPath = parsePath(
                valueFor(properties, WATCHER_PROCESSED_PATH_KEY),
                WATCHER_PROCESSED_PATH_KEY);
        validateDifferentDirectories(watcherInboxPath, watcherProcessedPath);
        this.watcherWorkerThreads = parsePositiveInt(
                valueFor(properties, WATCHER_WORKER_THREADS_KEY),
                WATCHER_WORKER_THREADS_KEY);
        this.watcherQueueCapacity = parsePositiveInt(
                valueFor(properties, WATCHER_QUEUE_CAPACITY_KEY),
                WATCHER_QUEUE_CAPACITY_KEY);
        this.watcherReconciliationIntervalMs = parsePositiveLong(
                valueFor(properties, WATCHER_RECONCILIATION_INTERVAL_MS_KEY),
                WATCHER_RECONCILIATION_INTERVAL_MS_KEY);
        this.watcherRetryDelayMs = parseZeroOrPositiveLong(
                valueFor(properties, WATCHER_RETRY_DELAY_MS_KEY),
                WATCHER_RETRY_DELAY_MS_KEY);
        this.watcherFileStabilityCheckIntervalMs = parsePositiveLong(
                valueFor(properties, WATCHER_FILE_STABILITY_CHECK_INTERVAL_MS_KEY),
                WATCHER_FILE_STABILITY_CHECK_INTERVAL_MS_KEY);
        this.watcherFileStabilityRequiredChecks = parseAtLeast(
                valueFor(properties, WATCHER_FILE_STABILITY_REQUIRED_CHECKS_KEY),
                WATCHER_FILE_STABILITY_REQUIRED_CHECKS_KEY,
                2);
        this.watcherFileStabilityMaxWaitMs = parsePositiveLong(
                valueFor(properties, WATCHER_FILE_STABILITY_MAX_WAIT_MS_KEY),
                WATCHER_FILE_STABILITY_MAX_WAIT_MS_KEY);
        if (watcherFileStabilityMaxWaitMs < watcherFileStabilityCheckIntervalMs) {
            throw new IllegalArgumentException(WATCHER_FILE_STABILITY_MAX_WAIT_MS_KEY
                    + " must be greater than or equal to "
                    + WATCHER_FILE_STABILITY_CHECK_INTERVAL_MS_KEY);
        }
    }

    public String getParserTcpHost() {
        return parserTcpHost;
    }

    public int getParserTcpPort() {
        return parserTcpPort;
    }

    public int getParserTcpConnectTimeoutMs() {
        return parserTcpConnectTimeoutMs;
    }

    public int getParserTcpReadTimeoutMs() {
        return parserTcpReadTimeoutMs;
    }

    public int getParserTcpMaxFilenameBytes() {
        return parserTcpMaxFilenameBytes;
    }

    public int getParserTcpMaxXmlBytes() {
        return parserTcpMaxXmlBytes;
    }

    public Path getWatcherInboxPath() {
        return watcherInboxPath;
    }

    public Path getWatcherProcessedPath() {
        return watcherProcessedPath;
    }

    public int getWatcherWorkerThreads() {
        return watcherWorkerThreads;
    }

    public int getWatcherQueueCapacity() {
        return watcherQueueCapacity;
    }

    public long getWatcherReconciliationIntervalMs() {
        return watcherReconciliationIntervalMs;
    }

    public long getWatcherRetryDelayMs() {
        return watcherRetryDelayMs;
    }

    public long getWatcherFileStabilityCheckIntervalMs() {
        return watcherFileStabilityCheckIntervalMs;
    }

    public int getWatcherFileStabilityRequiredChecks() {
        return watcherFileStabilityRequiredChecks;
    }

    public long getWatcherFileStabilityMaxWaitMs() {
        return watcherFileStabilityMaxWaitMs;
    }

    private static Properties loadProperties() {
        Properties properties = new Properties();
        ClassLoader classLoader = Thread.currentThread().getContextClassLoader();

        try (InputStream input = classLoader.getResourceAsStream(CONFIG_RESOURCE)) {
            if (input == null) {
                throw new IllegalStateException("Cannot load " + CONFIG_RESOURCE + " from the classpath");
            }
            properties.load(input);
        } catch (IOException e) {
            throw new IllegalStateException("Cannot load " + CONFIG_RESOURCE + " from the classpath", e);
        }

        return properties;
    }

    private static String valueFor(Properties properties, String key) {
        String systemValue = System.getProperty(key);
        return systemValue != null ? systemValue : properties.getProperty(key);
    }

    private static int parsePort(String value, String key) {
        String portText = requireNotBlank(value, key);
        int port;

        try {
            port = Integer.parseInt(portText);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(key + " must be an integer", e);
        }

        if (port < 1 || port > 65535) {
            throw new IllegalArgumentException(key + " must be between 1 and 65535");
        }

        return port;
    }

    private static int parsePositiveInt(String value, String key) {
        String text = requireNotBlank(value, key);
        int parsed;

        try {
            parsed = Integer.parseInt(text);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(key + " must be an integer", e);
        }

        if (parsed <= 0) {
            throw new IllegalArgumentException(key + " must be greater than zero");
        }

        return parsed;
    }

    private static long parsePositiveLong(String value, String key) {
        long parsed = parseLong(value, key);
        if (parsed <= 0) {
            throw new IllegalArgumentException(key + " must be greater than zero");
        }
        return parsed;
    }

    private static long parseZeroOrPositiveLong(String value, String key) {
        long parsed = parseLong(value, key);
        if (parsed < 0) {
            throw new IllegalArgumentException(key + " must be zero or greater");
        }
        return parsed;
    }

    private static int parseAtLeast(String value, String key, int minimum) {
        int parsed = parsePositiveInt(value, key);
        if (parsed < minimum) {
            throw new IllegalArgumentException(key + " must be at least " + minimum);
        }
        return parsed;
    }

    private static long parseLong(String value, String key) {
        String text = requireNotBlank(value, key);

        try {
            return Long.parseLong(text);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(key + " must be an integer", e);
        }
    }

    private static Path parsePath(String value, String key) {
        return Path.of(requireNotBlank(value, key));
    }

    private static void validateDifferentDirectories(Path inboxPath, Path processedPath) {
        Path normalizedInbox = inboxPath.toAbsolutePath().normalize();
        Path normalizedProcessed = processedPath.toAbsolutePath().normalize();
        if (normalizedInbox.equals(normalizedProcessed)) {
            throw new IllegalArgumentException(WATCHER_INBOX_PATH_KEY
                    + " and "
                    + WATCHER_PROCESSED_PATH_KEY
                    + " must not resolve to the same directory");
        }
    }

    private static String requireNotBlank(String value, String key) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(key + " must not be blank");
        }
        return value;
    }
}
