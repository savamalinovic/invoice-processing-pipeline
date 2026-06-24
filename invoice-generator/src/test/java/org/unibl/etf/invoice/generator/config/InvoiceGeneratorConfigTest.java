package org.unibl.etf.invoice.generator.config;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.Properties;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class InvoiceGeneratorConfigTest {
    private static final String[] KEYS = {
            InvoiceGeneratorConfig.OUTPUT_DIRECTORY_KEY,
            InvoiceGeneratorConfig.STAGING_DIRECTORY_KEY,
            InvoiceGeneratorConfig.MANIFEST_PATH_KEY,
            InvoiceGeneratorConfig.UNIQUE_INVOICE_COUNT_KEY,
            InvoiceGeneratorConfig.AUTO_APPROVAL_COUNT_KEY,
            InvoiceGeneratorConfig.PENDING_APPROVAL_COUNT_KEY,
            InvoiceGeneratorConfig.INVALID_COUNT_KEY,
            InvoiceGeneratorConfig.DUPLICATE_FILE_COUNT_KEY,
            InvoiceGeneratorConfig.MALFORMED_FILE_COUNT_KEY,
            InvoiceGeneratorConfig.SEED_KEY,
            InvoiceGeneratorConfig.FILE_PREFIX_KEY,
            InvoiceGeneratorConfig.RELEASE_MODE_KEY,
            InvoiceGeneratorConfig.RELEASE_DELAY_MS_KEY,
            InvoiceGeneratorConfig.OVERWRITE_KEY,
            InvoiceGeneratorConfig.CLEAN_STAGING_ON_START_KEY,
            InvoiceGeneratorConfig.INVOICE_ID_PREFIX_KEY,
            InvoiceGeneratorConfig.CLIENT_JIB_PREFIX_KEY
    };

    private final Map<String, String> originalProperties = new HashMap<>();

    @BeforeEach
    void rememberProperties() {
        for (String key : KEYS) {
            originalProperties.put(key, System.getProperty(key));
            System.clearProperty(key);
        }
    }

    @AfterEach
    void restoreProperties() {
        for (String key : KEYS) {
            String value = originalProperties.get(key);
            if (value == null) {
                System.clearProperty(key);
            } else {
                System.setProperty(key, value);
            }
        }
    }

    @Test
    void loadsDefaultsFromClasspath() {
        InvoiceGeneratorConfig config = new InvoiceGeneratorConfig();

        assertEquals(Path.of("/invoices/inbox").toAbsolutePath().normalize(), config.getOutputDirectory());
        assertEquals(Path.of("/invoices/generator-staging").toAbsolutePath().normalize(), config.getStagingDirectory());
        assertEquals(Path.of("/invoices/generated-invoices-manifest.csv").toAbsolutePath().normalize(), config.getManifestPath());
        assertEquals(100, config.getUniqueInvoiceCount());
        assertEquals(55, config.getAutoApprovalCount());
        assertEquals(25, config.getPendingApprovalCount());
        assertEquals(20, config.getInvalidCount());
        assertEquals(5, config.getDuplicateFileCount());
        assertEquals(2, config.getMalformedFileCount());
        assertEquals(202605L, config.getSeed());
        assertEquals(ReleaseMode.BURST, config.getReleaseMode());
        assertFalse(config.isOverwrite());
        assertTrue(config.isCleanStagingOnStart());
    }

    @Test
    void systemPropertiesOverrideFileValues() {
        System.setProperty(InvoiceGeneratorConfig.OUTPUT_DIRECTORY_KEY, "/tmp/generator-out");
        System.setProperty(InvoiceGeneratorConfig.STAGING_DIRECTORY_KEY, "/tmp/generator-stage");
        System.setProperty(InvoiceGeneratorConfig.MANIFEST_PATH_KEY, "/tmp/generator-manifest.csv");
        System.setProperty(InvoiceGeneratorConfig.SEED_KEY, "99");
        System.setProperty(InvoiceGeneratorConfig.FILE_PREFIX_KEY, "demo-");
        System.setProperty(InvoiceGeneratorConfig.RELEASE_MODE_KEY, "paced");
        System.setProperty(InvoiceGeneratorConfig.RELEASE_DELAY_MS_KEY, "3");
        System.setProperty(InvoiceGeneratorConfig.OVERWRITE_KEY, "true");

        InvoiceGeneratorConfig config = new InvoiceGeneratorConfig();

        assertEquals(Path.of("/tmp/generator-out").toAbsolutePath().normalize(), config.getOutputDirectory());
        assertEquals(Path.of("/tmp/generator-stage").toAbsolutePath().normalize(), config.getStagingDirectory());
        assertEquals(Path.of("/tmp/generator-manifest.csv").toAbsolutePath().normalize(), config.getManifestPath());
        assertEquals(99L, config.getSeed());
        assertEquals("demo-", config.getFilePrefix());
        assertEquals(ReleaseMode.PACED, config.getReleaseMode());
        assertEquals(3L, config.getReleaseDelayMs());
        assertTrue(config.isOverwrite());
    }

    @Test
    void rejectsInvalidConfigurationValues() {
        assertInvalid(InvoiceGeneratorConfig.UNIQUE_INVOICE_COUNT_KEY, "99");
        assertInvalid(InvoiceGeneratorConfig.AUTO_APPROVAL_COUNT_KEY, "-1");
        assertInvalid(InvoiceGeneratorConfig.PENDING_APPROVAL_COUNT_KEY, "-1");
        assertInvalid(InvoiceGeneratorConfig.INVALID_COUNT_KEY, "-1");
        assertInvalid(InvoiceGeneratorConfig.DUPLICATE_FILE_COUNT_KEY, "-1");
        assertInvalid(InvoiceGeneratorConfig.MALFORMED_FILE_COUNT_KEY, "-1");
        assertInvalid(InvoiceGeneratorConfig.RELEASE_MODE_KEY, "SLOW");
        assertInvalid(InvoiceGeneratorConfig.RELEASE_DELAY_MS_KEY, "-1");
        assertInvalid(InvoiceGeneratorConfig.FILE_PREFIX_KEY, "   ");
        assertInvalid(InvoiceGeneratorConfig.INVOICE_ID_PREFIX_KEY, "   ");
        assertInvalid(InvoiceGeneratorConfig.CLIENT_JIB_PREFIX_KEY, "9000A");
        assertInvalid(InvoiceGeneratorConfig.CLIENT_JIB_PREFIX_KEY, "1234567890123");
    }

    @Test
    void rejectsCountMismatch() {
        Properties properties = defaults();
        properties.setProperty(InvoiceGeneratorConfig.INVALID_COUNT_KEY, "21");

        assertThrows(IllegalArgumentException.class, () -> new InvoiceGeneratorConfig(properties));
    }

    @Test
    void duplicateFilesRequireAtLeastOneValidInvoice() {
        Properties properties = defaults();
        properties.setProperty(InvoiceGeneratorConfig.AUTO_APPROVAL_COUNT_KEY, "0");
        properties.setProperty(InvoiceGeneratorConfig.PENDING_APPROVAL_COUNT_KEY, "0");
        properties.setProperty(InvoiceGeneratorConfig.INVALID_COUNT_KEY, "100");

        assertThrows(IllegalArgumentException.class, () -> new InvoiceGeneratorConfig(properties));
    }

    @Test
    void rejectsBlankAndSamePaths() {
        assertInvalid(InvoiceGeneratorConfig.OUTPUT_DIRECTORY_KEY, " ");
        assertInvalid(InvoiceGeneratorConfig.STAGING_DIRECTORY_KEY, " ");
        assertInvalid(InvoiceGeneratorConfig.MANIFEST_PATH_KEY, " ");

        Properties properties = defaults();
        properties.setProperty(InvoiceGeneratorConfig.OUTPUT_DIRECTORY_KEY, "/tmp/same-path");
        properties.setProperty(InvoiceGeneratorConfig.STAGING_DIRECTORY_KEY, "/tmp/../tmp/same-path");

        assertThrows(IllegalArgumentException.class, () -> new InvoiceGeneratorConfig(properties));
    }

    @Test
    void positiveDelayIsMeaningfulOnlyInPacedMode() {
        Properties properties = defaults();
        properties.setProperty(InvoiceGeneratorConfig.RELEASE_DELAY_MS_KEY, "1");

        assertThrows(IllegalArgumentException.class, () -> new InvoiceGeneratorConfig(properties));

        properties.setProperty(InvoiceGeneratorConfig.RELEASE_MODE_KEY, "PACED");
        assertDoesNotThrow(() -> new InvoiceGeneratorConfig(properties));
    }

    @Test
    void safeToStringOmitsCredentialsAndIncludesCounts() {
        InvoiceGeneratorConfig config = new InvoiceGeneratorConfig(defaults());

        String text = config.toString();

        assertTrue(text.contains("uniqueInvoiceCount=100"));
        assertTrue(text.contains("duplicateFileCount=5"));
        assertFalse(text.toLowerCase().contains("password"));
    }

    private static void assertInvalid(String key, String value) {
        Properties properties = defaults();
        properties.setProperty(key, value);
        assertThrows(IllegalArgumentException.class, () -> new InvoiceGeneratorConfig(properties));
    }

    public static Properties defaults() {
        Properties properties = new Properties();
        properties.setProperty(InvoiceGeneratorConfig.OUTPUT_DIRECTORY_KEY, "/tmp/out");
        properties.setProperty(InvoiceGeneratorConfig.STAGING_DIRECTORY_KEY, "/tmp/staging");
        properties.setProperty(InvoiceGeneratorConfig.MANIFEST_PATH_KEY, "/tmp/generated-invoices-manifest.csv");
        properties.setProperty(InvoiceGeneratorConfig.UNIQUE_INVOICE_COUNT_KEY, "100");
        properties.setProperty(InvoiceGeneratorConfig.AUTO_APPROVAL_COUNT_KEY, "55");
        properties.setProperty(InvoiceGeneratorConfig.PENDING_APPROVAL_COUNT_KEY, "25");
        properties.setProperty(InvoiceGeneratorConfig.INVALID_COUNT_KEY, "20");
        properties.setProperty(InvoiceGeneratorConfig.DUPLICATE_FILE_COUNT_KEY, "5");
        properties.setProperty(InvoiceGeneratorConfig.MALFORMED_FILE_COUNT_KEY, "2");
        properties.setProperty(InvoiceGeneratorConfig.SEED_KEY, "202605");
        properties.setProperty(InvoiceGeneratorConfig.FILE_PREFIX_KEY, "invoice-");
        properties.setProperty(InvoiceGeneratorConfig.RELEASE_MODE_KEY, "BURST");
        properties.setProperty(InvoiceGeneratorConfig.RELEASE_DELAY_MS_KEY, "0");
        properties.setProperty(InvoiceGeneratorConfig.OVERWRITE_KEY, "false");
        properties.setProperty(InvoiceGeneratorConfig.CLEAN_STAGING_ON_START_KEY, "true");
        properties.setProperty(InvoiceGeneratorConfig.INVOICE_ID_PREFIX_KEY, "INV-DEMO-");
        properties.setProperty(InvoiceGeneratorConfig.CLIENT_JIB_PREFIX_KEY, "9000000");
        return properties;
    }
}
