package org.unibl.etf.invoice.validator.config;

import java.io.IOException;
import java.io.InputStream;
import java.util.Properties;

public class ValidatorConfig {
    private static final String CONFIG_RESOURCE = "validator.properties";
    private static final String REGISTRY_PORT_KEY = "rmi.registry.port";
    private static final String SERVICE_NAME_KEY = "rmi.service.name";
    private static final String SERVER_HOSTNAME_KEY = "rmi.server.hostname";

    private final int registryPort;
    private final String serviceName;
    private final String serverHostname;

    public ValidatorConfig() {
        Properties properties = loadProperties();
        this.registryPort = parseRegistryPort(valueFor(properties, REGISTRY_PORT_KEY));
        this.serviceName = requireNotBlank(valueFor(properties, SERVICE_NAME_KEY), SERVICE_NAME_KEY);
        this.serverHostname = requireNotBlank(valueFor(properties, SERVER_HOSTNAME_KEY), SERVER_HOSTNAME_KEY);
    }

    public int getRegistryPort() {
        return registryPort;
    }

    public String getServiceName() {
        return serviceName;
    }

    public String getServerHostname() {
        return serverHostname;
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

    private static int parseRegistryPort(String value) {
        String portText = requireNotBlank(value, REGISTRY_PORT_KEY);
        int port;

        try {
            port = Integer.parseInt(portText);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(REGISTRY_PORT_KEY + " must be an integer", e);
        }

        if (port < 1 || port > 65535) {
            throw new IllegalArgumentException(REGISTRY_PORT_KEY + " must be between 1 and 65535");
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
