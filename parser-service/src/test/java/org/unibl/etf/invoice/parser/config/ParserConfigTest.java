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

    private String previousHost;
    private String previousPort;
    private String previousServiceName;

    @BeforeEach
    void saveSystemProperties() {
        previousHost = System.getProperty(VALIDATOR_RMI_HOST_KEY);
        previousPort = System.getProperty(VALIDATOR_RMI_PORT_KEY);
        previousServiceName = System.getProperty(VALIDATOR_RMI_SERVICE_NAME_KEY);
        clearManagedSystemProperties();
    }

    @AfterEach
    void restoreSystemProperties() {
        restoreSystemProperty(VALIDATOR_RMI_HOST_KEY, previousHost);
        restoreSystemProperty(VALIDATOR_RMI_PORT_KEY, previousPort);
        restoreSystemProperty(VALIDATOR_RMI_SERVICE_NAME_KEY, previousServiceName);
    }

    @Test
    void loadsDefaultValues() {
        ParserConfig config = new ParserConfig();

        assertEquals("127.0.0.1", config.getValidatorRmiHost());
        assertEquals(1099, config.getValidatorRmiPort());
        assertEquals("InvoiceValidationService", config.getValidatorRmiServiceName());
    }

    @Test
    void systemPropertiesOverrideDefaults() {
        System.setProperty(VALIDATOR_RMI_HOST_KEY, "localhost");
        System.setProperty(VALIDATOR_RMI_PORT_KEY, "2099");
        System.setProperty(VALIDATOR_RMI_SERVICE_NAME_KEY, "CustomValidator");

        ParserConfig config = new ParserConfig();

        assertEquals("localhost", config.getValidatorRmiHost());
        assertEquals(2099, config.getValidatorRmiPort());
        assertEquals("CustomValidator", config.getValidatorRmiServiceName());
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

    private static void clearManagedSystemProperties() {
        System.clearProperty(VALIDATOR_RMI_HOST_KEY);
        System.clearProperty(VALIDATOR_RMI_PORT_KEY);
        System.clearProperty(VALIDATOR_RMI_SERVICE_NAME_KEY);
    }

    private static void restoreSystemProperty(String key, String value) {
        if (value == null) {
            System.clearProperty(key);
        } else {
            System.setProperty(key, value);
        }
    }
}
