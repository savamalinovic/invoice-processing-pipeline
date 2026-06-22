package org.unibl.etf.invoice.watcher.config;

import java.io.IOException;
import java.io.InputStream;
import java.util.Properties;

public class WatcherConfig {
    private static final String CONFIG_RESOURCE = "watcher.properties";
    private static final String PARSER_TCP_HOST_KEY = "parser.tcp.host";
    private static final String PARSER_TCP_PORT_KEY = "parser.tcp.port";
    private static final String PARSER_TCP_CONNECT_TIMEOUT_MS_KEY = "parser.tcp.connect.timeout.ms";
    private static final String PARSER_TCP_READ_TIMEOUT_MS_KEY = "parser.tcp.read.timeout.ms";
    private static final String PARSER_TCP_MAX_FILENAME_BYTES_KEY = "parser.tcp.max.filename.bytes";
    private static final String PARSER_TCP_MAX_XML_BYTES_KEY = "parser.tcp.max.xml.bytes";

    private final String parserTcpHost;
    private final int parserTcpPort;
    private final int parserTcpConnectTimeoutMs;
    private final int parserTcpReadTimeoutMs;
    private final int parserTcpMaxFilenameBytes;
    private final int parserTcpMaxXmlBytes;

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
