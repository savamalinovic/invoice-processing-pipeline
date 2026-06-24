package org.unibl.etf.invoice.generator.config;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Objects;
import java.util.Properties;

public final class InvoiceGeneratorConfig {
    public static final String OUTPUT_DIRECTORY_KEY = "generator.output.directory";
    public static final String STAGING_DIRECTORY_KEY = "generator.staging.directory";
    public static final String MANIFEST_PATH_KEY = "generator.manifest.path";
    public static final String UNIQUE_INVOICE_COUNT_KEY = "generator.unique.invoice.count";
    public static final String AUTO_APPROVAL_COUNT_KEY = "generator.auto.approval.count";
    public static final String PENDING_APPROVAL_COUNT_KEY = "generator.pending.approval.count";
    public static final String INVALID_COUNT_KEY = "generator.invalid.count";
    public static final String DUPLICATE_FILE_COUNT_KEY = "generator.duplicate.file.count";
    public static final String MALFORMED_FILE_COUNT_KEY = "generator.malformed.file.count";
    public static final String SEED_KEY = "generator.seed";
    public static final String FILE_PREFIX_KEY = "generator.file.prefix";
    public static final String RELEASE_MODE_KEY = "generator.release.mode";
    public static final String RELEASE_DELAY_MS_KEY = "generator.release.delay.ms";
    public static final String OVERWRITE_KEY = "generator.overwrite";
    public static final String CLEAN_STAGING_ON_START_KEY = "generator.clean.staging.on.start";
    public static final String INVOICE_ID_PREFIX_KEY = "generator.invoice.id.prefix";
    public static final String CLIENT_JIB_PREFIX_KEY = "generator.client.jib.prefix";

    private static final String CONFIG_RESOURCE = "invoice-generator.properties";
    private static final int MINIMUM_UNIQUE_INVOICE_COUNT = 100;
    private static final int MAX_EXTRA_FILE_COUNT = 10_000;

    private final Path outputDirectory;
    private final Path stagingDirectory;
    private final Path manifestPath;
    private final int uniqueInvoiceCount;
    private final int autoApprovalCount;
    private final int pendingApprovalCount;
    private final int invalidCount;
    private final int duplicateFileCount;
    private final int malformedFileCount;
    private final long seed;
    private final String filePrefix;
    private final ReleaseMode releaseMode;
    private final long releaseDelayMs;
    private final boolean overwrite;
    private final boolean cleanStagingOnStart;
    private final String invoiceIdPrefix;
    private final String clientJibPrefix;

    public InvoiceGeneratorConfig() {
        this(loadProperties());
    }

    public InvoiceGeneratorConfig(Properties properties) {
        Objects.requireNonNull(properties, "properties must not be null");
        this.outputDirectory = parsePath(valueFor(properties, OUTPUT_DIRECTORY_KEY), OUTPUT_DIRECTORY_KEY);
        this.stagingDirectory = parsePath(valueFor(properties, STAGING_DIRECTORY_KEY), STAGING_DIRECTORY_KEY);
        this.manifestPath = parsePath(valueFor(properties, MANIFEST_PATH_KEY), MANIFEST_PATH_KEY);
        this.uniqueInvoiceCount = parseIntAtLeast(
                valueFor(properties, UNIQUE_INVOICE_COUNT_KEY),
                UNIQUE_INVOICE_COUNT_KEY,
                MINIMUM_UNIQUE_INVOICE_COUNT);
        this.autoApprovalCount = parseZeroOrPositiveInt(
                valueFor(properties, AUTO_APPROVAL_COUNT_KEY),
                AUTO_APPROVAL_COUNT_KEY);
        this.pendingApprovalCount = parseZeroOrPositiveInt(
                valueFor(properties, PENDING_APPROVAL_COUNT_KEY),
                PENDING_APPROVAL_COUNT_KEY);
        this.invalidCount = parseZeroOrPositiveInt(valueFor(properties, INVALID_COUNT_KEY), INVALID_COUNT_KEY);
        this.duplicateFileCount = parseBoundedZeroOrPositiveInt(
                valueFor(properties, DUPLICATE_FILE_COUNT_KEY),
                DUPLICATE_FILE_COUNT_KEY);
        this.malformedFileCount = parseBoundedZeroOrPositiveInt(
                valueFor(properties, MALFORMED_FILE_COUNT_KEY),
                MALFORMED_FILE_COUNT_KEY);
        this.seed = parseLong(valueFor(properties, SEED_KEY), SEED_KEY);
        this.filePrefix = requireNotBlank(valueFor(properties, FILE_PREFIX_KEY), FILE_PREFIX_KEY);
        this.releaseMode = parseReleaseMode(valueFor(properties, RELEASE_MODE_KEY));
        this.releaseDelayMs = parseZeroOrPositiveLong(valueFor(properties, RELEASE_DELAY_MS_KEY), RELEASE_DELAY_MS_KEY);
        this.overwrite = parseBoolean(valueFor(properties, OVERWRITE_KEY), OVERWRITE_KEY);
        this.cleanStagingOnStart = parseBoolean(valueFor(properties, CLEAN_STAGING_ON_START_KEY), CLEAN_STAGING_ON_START_KEY);
        this.invoiceIdPrefix = requireNotBlank(valueFor(properties, INVOICE_ID_PREFIX_KEY), INVOICE_ID_PREFIX_KEY);
        this.clientJibPrefix = validateClientJibPrefix(valueFor(properties, CLIENT_JIB_PREFIX_KEY));

        validatePaths();
        validateCounts();
        validateReleaseDelay();
    }

    public Path getOutputDirectory() {
        return outputDirectory;
    }

    public Path getStagingDirectory() {
        return stagingDirectory;
    }

    public Path getManifestPath() {
        return manifestPath;
    }

    public int getUniqueInvoiceCount() {
        return uniqueInvoiceCount;
    }

    public int getAutoApprovalCount() {
        return autoApprovalCount;
    }

    public int getPendingApprovalCount() {
        return pendingApprovalCount;
    }

    public int getInvalidCount() {
        return invalidCount;
    }

    public int getDuplicateFileCount() {
        return duplicateFileCount;
    }

    public int getMalformedFileCount() {
        return malformedFileCount;
    }

    public long getSeed() {
        return seed;
    }

    public String getFilePrefix() {
        return filePrefix;
    }

    public ReleaseMode getReleaseMode() {
        return releaseMode;
    }

    public long getReleaseDelayMs() {
        return releaseDelayMs;
    }

    public boolean isOverwrite() {
        return overwrite;
    }

    public boolean isCleanStagingOnStart() {
        return cleanStagingOnStart;
    }

    public String getInvoiceIdPrefix() {
        return invoiceIdPrefix;
    }

    public String getClientJibPrefix() {
        return clientJibPrefix;
    }

    public int getTotalFileCount() {
        return uniqueInvoiceCount + duplicateFileCount + malformedFileCount;
    }

    @Override
    public String toString() {
        return "InvoiceGeneratorConfig{"
                + "outputDirectory=" + outputDirectory
                + ", stagingDirectory=" + stagingDirectory
                + ", manifestPath=" + manifestPath
                + ", uniqueInvoiceCount=" + uniqueInvoiceCount
                + ", autoApprovalCount=" + autoApprovalCount
                + ", pendingApprovalCount=" + pendingApprovalCount
                + ", invalidCount=" + invalidCount
                + ", duplicateFileCount=" + duplicateFileCount
                + ", malformedFileCount=" + malformedFileCount
                + ", seed=" + seed
                + ", filePrefix='" + filePrefix + '\''
                + ", releaseMode=" + releaseMode
                + ", releaseDelayMs=" + releaseDelayMs
                + ", overwrite=" + overwrite
                + ", cleanStagingOnStart=" + cleanStagingOnStart
                + ", invoiceIdPrefix='" + invoiceIdPrefix + '\''
                + ", clientJibPrefix='" + clientJibPrefix + '\''
                + '}';
    }

    private static Properties loadProperties() {
        Properties properties = new Properties();
        ClassLoader classLoader = Thread.currentThread().getContextClassLoader();
        try (InputStream input = classLoader.getResourceAsStream(CONFIG_RESOURCE)) {
            if (input == null) {
                throw new IllegalStateException("Cannot load " + CONFIG_RESOURCE + " from the classpath");
            }
            properties.load(input);
            return properties;
        } catch (IOException e) {
            throw new IllegalStateException("Cannot load " + CONFIG_RESOURCE + " from the classpath", e);
        }
    }

    private static String valueFor(Properties properties, String key) {
        String systemValue = System.getProperty(key);
        return systemValue != null ? systemValue : properties.getProperty(key);
    }

    private static Path parsePath(String value, String key) {
        return Path.of(requireNotBlank(value, key)).toAbsolutePath().normalize();
    }

    private static int parseIntAtLeast(String value, String key, int minimum) {
        int parsed = parseZeroOrPositiveInt(value, key);
        if (parsed < minimum) {
            throw new IllegalArgumentException(key + " must be at least " + minimum);
        }
        return parsed;
    }

    private static int parseBoundedZeroOrPositiveInt(String value, String key) {
        int parsed = parseZeroOrPositiveInt(value, key);
        if (parsed > MAX_EXTRA_FILE_COUNT) {
            throw new IllegalArgumentException(key + " must not exceed " + MAX_EXTRA_FILE_COUNT);
        }
        return parsed;
    }

    private static int parseZeroOrPositiveInt(String value, String key) {
        String text = requireNotBlank(value, key);
        try {
            int parsed = Integer.parseInt(text);
            if (parsed < 0) {
                throw new IllegalArgumentException(key + " must be zero or greater");
            }
            return parsed;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(key + " must be an integer", e);
        }
    }

    private static long parseLong(String value, String key) {
        String text = requireNotBlank(value, key);
        try {
            return Long.parseLong(text);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(key + " must be an integer", e);
        }
    }

    private static long parseZeroOrPositiveLong(String value, String key) {
        long parsed = parseLong(value, key);
        if (parsed < 0) {
            throw new IllegalArgumentException(key + " must be zero or greater");
        }
        return parsed;
    }

    private static boolean parseBoolean(String value, String key) {
        String text = requireNotBlank(value, key).toLowerCase(Locale.ROOT);
        if ("true".equals(text)) {
            return true;
        }
        if ("false".equals(text)) {
            return false;
        }
        throw new IllegalArgumentException(key + " must be true or false");
    }

    private static ReleaseMode parseReleaseMode(String value) {
        String text = requireNotBlank(value, RELEASE_MODE_KEY).toUpperCase(Locale.ROOT);
        try {
            return ReleaseMode.valueOf(text);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException(RELEASE_MODE_KEY + " must be BURST or PACED", e);
        }
    }

    private static String validateClientJibPrefix(String value) {
        String text = requireNotBlank(value, CLIENT_JIB_PREFIX_KEY);
        for (int i = 0; i < text.length(); i++) {
            if (!Character.isDigit(text.charAt(i))) {
                throw new IllegalArgumentException(CLIENT_JIB_PREFIX_KEY + " must contain only decimal digits");
            }
        }
        if (text.length() > 12) {
            throw new IllegalArgumentException(CLIENT_JIB_PREFIX_KEY
                    + " must leave enough digits for a unique 13-digit JIB");
        }
        return text;
    }

    private void validatePaths() {
        if (outputDirectory.equals(stagingDirectory)) {
            throw new IllegalArgumentException(OUTPUT_DIRECTORY_KEY + " and " + STAGING_DIRECTORY_KEY
                    + " must not be the same normalized path");
        }
        if (manifestPath.getFileName() == null) {
            throw new IllegalArgumentException(MANIFEST_PATH_KEY + " must include a file name");
        }
    }

    private void validateCounts() {
        int sum = autoApprovalCount + pendingApprovalCount + invalidCount;
        if (sum != uniqueInvoiceCount) {
            throw new IllegalArgumentException(AUTO_APPROVAL_COUNT_KEY + " + " + PENDING_APPROVAL_COUNT_KEY
                    + " + " + INVALID_COUNT_KEY + " must equal " + UNIQUE_INVOICE_COUNT_KEY);
        }
        if (duplicateFileCount > 0 && autoApprovalCount + pendingApprovalCount == 0) {
            throw new IllegalArgumentException(DUPLICATE_FILE_COUNT_KEY
                    + " requires at least one generated valid invoice to duplicate");
        }
    }

    private void validateReleaseDelay() {
        if (releaseMode == ReleaseMode.BURST && releaseDelayMs > 0) {
            throw new IllegalArgumentException(RELEASE_DELAY_MS_KEY
                    + " may be positive only when " + RELEASE_MODE_KEY + " is PACED");
        }
    }

    private static String requireNotBlank(String value, String key) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(key + " must not be blank");
        }
        return value.trim();
    }
}
