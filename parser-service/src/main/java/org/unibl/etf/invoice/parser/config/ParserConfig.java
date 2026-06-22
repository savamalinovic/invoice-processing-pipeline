package org.unibl.etf.invoice.parser.config;

import java.io.IOException;
import java.io.InputStream;
import java.util.Properties;

public class ParserConfig {
    private static final String CONFIG_RESOURCE = "parser.properties";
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

    private final String validatorRmiHost;
    private final int validatorRmiPort;
    private final String validatorRmiServiceName;
    private final String parserTcpBindHost;
    private final int parserTcpPort;
    private final int parserTcpWorkerThreads;
    private final int parserTcpQueueCapacity;
    private final int parserTcpSocketReadTimeoutMs;
    private final int parserTcpMaxFilenameBytes;
    private final int parserTcpMaxXmlBytes;

    public ParserConfig() {
        Properties properties = loadProperties();
        this.validatorRmiHost = requireNotBlank(valueFor(properties, VALIDATOR_RMI_HOST_KEY), VALIDATOR_RMI_HOST_KEY);
        this.validatorRmiPort = parsePort(valueFor(properties, VALIDATOR_RMI_PORT_KEY), VALIDATOR_RMI_PORT_KEY);
        this.validatorRmiServiceName = requireNotBlank(
                valueFor(properties, VALIDATOR_RMI_SERVICE_NAME_KEY),
                VALIDATOR_RMI_SERVICE_NAME_KEY);
        this.parserTcpBindHost = requireNotBlank(
                valueFor(properties, PARSER_TCP_BIND_HOST_KEY),
                PARSER_TCP_BIND_HOST_KEY);
        this.parserTcpPort = parsePort(valueFor(properties, PARSER_TCP_PORT_KEY), PARSER_TCP_PORT_KEY);
        this.parserTcpWorkerThreads = parsePositiveInt(
                valueFor(properties, PARSER_TCP_WORKER_THREADS_KEY),
                PARSER_TCP_WORKER_THREADS_KEY);
        this.parserTcpQueueCapacity = parsePositiveInt(
                valueFor(properties, PARSER_TCP_QUEUE_CAPACITY_KEY),
                PARSER_TCP_QUEUE_CAPACITY_KEY);
        this.parserTcpSocketReadTimeoutMs = parsePositiveInt(
                valueFor(properties, PARSER_TCP_SOCKET_READ_TIMEOUT_MS_KEY),
                PARSER_TCP_SOCKET_READ_TIMEOUT_MS_KEY);
        this.parserTcpMaxFilenameBytes = parsePositiveInt(
                valueFor(properties, PARSER_TCP_MAX_FILENAME_BYTES_KEY),
                PARSER_TCP_MAX_FILENAME_BYTES_KEY);
        this.parserTcpMaxXmlBytes = parsePositiveInt(
                valueFor(properties, PARSER_TCP_MAX_XML_BYTES_KEY),
                PARSER_TCP_MAX_XML_BYTES_KEY);
    }

    public String getValidatorRmiHost() {
        return validatorRmiHost;
    }

    public int getValidatorRmiPort() {
        return validatorRmiPort;
    }

    public String getValidatorRmiServiceName() {
        return validatorRmiServiceName;
    }

    public String getParserTcpBindHost() {
        return parserTcpBindHost;
    }

    public int getParserTcpPort() {
        return parserTcpPort;
    }

    public int getParserTcpWorkerThreads() {
        return parserTcpWorkerThreads;
    }

    public int getParserTcpQueueCapacity() {
        return parserTcpQueueCapacity;
    }

    public int getParserTcpSocketReadTimeoutMs() {
        return parserTcpSocketReadTimeoutMs;
    }

    public int getParserTcpMaxFilenameBytes() {
        return parserTcpMaxFilenameBytes;
    }

    public int getParserTcpMaxXmlBytes() {
        return parserTcpMaxXmlBytes;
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

    private static String requireNotBlank(String value, String key) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(key + " must not be blank");
        }
        return value;
    }
}
