package org.unibl.etf.invoice.validator.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ValidatorConfigTest {
    private static final String REGISTRY_PORT_KEY = "rmi.registry.port";
    private static final String SERVICE_NAME_KEY = "rmi.service.name";
    private static final String SERVER_HOSTNAME_KEY = "rmi.server.hostname";

    private String previousRegistryPort;
    private String previousServiceName;
    private String previousServerHostname;

    @BeforeEach
    void saveSystemProperties() {
        previousRegistryPort = System.getProperty(REGISTRY_PORT_KEY);
        previousServiceName = System.getProperty(SERVICE_NAME_KEY);
        previousServerHostname = System.getProperty(SERVER_HOSTNAME_KEY);
        clearManagedSystemProperties();
    }

    @AfterEach
    void restoreSystemProperties() {
        restoreSystemProperty(REGISTRY_PORT_KEY, previousRegistryPort);
        restoreSystemProperty(SERVICE_NAME_KEY, previousServiceName);
        restoreSystemProperty(SERVER_HOSTNAME_KEY, previousServerHostname);
    }

    @Test
    void loadsDefaultValuesFromValidatorProperties() {
        ValidatorConfig config = new ValidatorConfig();

        assertEquals(1099, config.getRegistryPort());
        assertEquals("InvoiceValidationService", config.getServiceName());
        assertEquals("127.0.0.1", config.getServerHostname());
    }

    @Test
    void systemPropertiesOverrideDefaults() {
        System.setProperty(REGISTRY_PORT_KEY, "2099");
        System.setProperty(SERVICE_NAME_KEY, "CustomValidationService");
        System.setProperty(SERVER_HOSTNAME_KEY, "localhost");

        ValidatorConfig config = new ValidatorConfig();

        assertEquals(2099, config.getRegistryPort());
        assertEquals("CustomValidationService", config.getServiceName());
        assertEquals("localhost", config.getServerHostname());
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "65536", "not-a-number"})
    void invalidPortsAreRejected(String port) {
        System.setProperty(REGISTRY_PORT_KEY, port);

        assertThrows(RuntimeException.class, ValidatorConfig::new);
    }

    @Test
    void blankServiceNamesAreRejected() {
        System.setProperty(SERVICE_NAME_KEY, "   ");

        assertThrows(IllegalArgumentException.class, ValidatorConfig::new);
    }

    private static void clearManagedSystemProperties() {
        System.clearProperty(REGISTRY_PORT_KEY);
        System.clearProperty(SERVICE_NAME_KEY);
        System.clearProperty(SERVER_HOSTNAME_KEY);
    }

    private static void restoreSystemProperty(String key, String value) {
        if (value == null) {
            System.clearProperty(key);
        } else {
            System.setProperty(key, value);
        }
    }
}
