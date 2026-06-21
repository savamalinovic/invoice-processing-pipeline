package org.unibl.etf.invoice.parser.config;

import java.io.IOException;
import java.io.InputStream;
import java.util.Properties;

public class ParserConfig {
    private static final String CONFIG_RESOURCE = "parser.properties";
    private static final String VALIDATOR_RMI_HOST_KEY = "validator.rmi.host";
    private static final String VALIDATOR_RMI_PORT_KEY = "validator.rmi.port";
    private static final String VALIDATOR_RMI_SERVICE_NAME_KEY = "validator.rmi.service.name";

    private final String validatorRmiHost;
    private final int validatorRmiPort;
    private final String validatorRmiServiceName;

    public ParserConfig() {
        Properties properties = loadProperties();
        this.validatorRmiHost = requireNotBlank(valueFor(properties, VALIDATOR_RMI_HOST_KEY), VALIDATOR_RMI_HOST_KEY);
        this.validatorRmiPort = parsePort(valueFor(properties, VALIDATOR_RMI_PORT_KEY));
        this.validatorRmiServiceName = requireNotBlank(
                valueFor(properties, VALIDATOR_RMI_SERVICE_NAME_KEY),
                VALIDATOR_RMI_SERVICE_NAME_KEY);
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

    private static int parsePort(String value) {
        String portText = requireNotBlank(value, VALIDATOR_RMI_PORT_KEY);
        int port;

        try {
            port = Integer.parseInt(portText);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(VALIDATOR_RMI_PORT_KEY + " must be an integer", e);
        }

        if (port < 1 || port > 65535) {
            throw new IllegalArgumentException(VALIDATOR_RMI_PORT_KEY + " must be between 1 and 65535");
        }

        return port;
    }

    private static String requireNotBlank(String value, String key) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(key + " must not be blank");
        }
        return value;
    }
}
