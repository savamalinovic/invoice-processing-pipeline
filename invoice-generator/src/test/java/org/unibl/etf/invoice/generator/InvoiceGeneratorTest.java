package org.unibl.etf.invoice.generator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Properties;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.unibl.etf.invoice.generator.config.InvoiceGeneratorConfig;
import org.unibl.etf.invoice.generator.config.ReleaseMode;
import org.unibl.etf.invoice.generator.planning.InvoiceGenerationPlanner;
import org.unibl.etf.invoice.generator.xml.InvoiceXmlWriter;

class InvoiceGeneratorTest {
    private static final Clock FIXED_CLOCK = Clock.fixed(Instant.parse("2026-06-21T10:15:30Z"), ZoneOffset.UTC);

    @TempDir
    Path temporaryDirectory;

    @Test
    void generatesFilesAndManifestThroughStaging() throws Exception {
        Path output = temporaryDirectory.resolve("out");
        Path staging = temporaryDirectory.resolve("staging");
        Path manifest = temporaryDirectory.resolve("generated-invoices-manifest.csv");
        InvoiceGeneratorConfig config = config(output, staging, manifest, false, ReleaseMode.BURST, 0);

        InvoiceGenerationResult result = generator(config).generate();

        assertEquals(107, result.getTotalFiles());
        assertEquals(100, result.getUniqueInvoiceCount());
        assertEquals(55, result.getAutoApprovalCount());
        assertEquals(25, result.getPendingApprovalCount());
        assertEquals(20, result.getInvalidCount());
        assertEquals(5, result.getDuplicateFileCount());
        assertEquals(2, result.getMalformedFileCount());
        assertEquals(107, xmlFiles(output).size());
        assertTrue(Files.exists(manifest));
        assertEquals(107, manifestDataRows(manifest));
        assertTrue(Files.list(staging).noneMatch(path -> path.getFileName().toString().endsWith(".tmp")));
    }

    @Test
    void overwriteFalseDetectsCollisionBeforeMovingAnything() throws Exception {
        Path output = temporaryDirectory.resolve("out");
        Path staging = temporaryDirectory.resolve("staging");
        Path manifest = temporaryDirectory.resolve("manifest.csv");
        Files.createDirectories(output);
        Files.writeString(output.resolve("invoice-001.xml"), "existing", StandardCharsets.UTF_8);
        InvoiceGeneratorConfig config = config(output, staging, manifest, false, ReleaseMode.BURST, 0);

        assertThrows(InvoiceGenerationException.class, () -> generator(config).generate());

        assertEquals("existing", Files.readString(output.resolve("invoice-001.xml"), StandardCharsets.UTF_8));
        assertEquals(1, xmlFiles(output).size());
        assertFalse(Files.exists(manifest));
    }

    @Test
    void overwriteTrueReplacesOnlyPlannedTargetsAndKeepsUnrelatedFiles() throws Exception {
        Path output = temporaryDirectory.resolve("out");
        Path staging = temporaryDirectory.resolve("staging");
        Path manifest = temporaryDirectory.resolve("manifest.csv");
        Files.createDirectories(output);
        Path plannedTarget = output.resolve("invoice-001.xml");
        Path unrelated = output.resolve("keep-me.xml");
        Files.writeString(plannedTarget, "old", StandardCharsets.UTF_8);
        Files.writeString(unrelated, "unrelated", StandardCharsets.UTF_8);
        InvoiceGeneratorConfig config = config(output, staging, manifest, true, ReleaseMode.BURST, 0);

        generator(config).generate();

        assertTrue(Files.readString(plannedTarget, StandardCharsets.UTF_8).startsWith("<?xml"));
        assertEquals("unrelated", Files.readString(unrelated, StandardCharsets.UTF_8));
    }

    @Test
    void repeatedGenerationFailsSafelyWhenOverwriteFalse() throws Exception {
        Path output = temporaryDirectory.resolve("out");
        Path staging = temporaryDirectory.resolve("staging");
        Path manifest = temporaryDirectory.resolve("manifest.csv");
        InvoiceGeneratorConfig config = config(output, staging, manifest, false, ReleaseMode.BURST, 0);

        generator(config).generate();

        assertThrows(InvoiceGenerationException.class, () -> generator(config).generate());
        assertEquals(107, xmlFiles(output).size());
    }

    @Test
    void pacedModePreservesInterruptStatus() throws Exception {
        Path output = temporaryDirectory.resolve("out");
        Path staging = temporaryDirectory.resolve("staging");
        Path manifest = temporaryDirectory.resolve("manifest.csv");
        InvoiceGeneratorConfig config = config(output, staging, manifest, false, ReleaseMode.PACED, 1);

        Thread.currentThread().interrupt();
        try {
            assertThrows(InvoiceGenerationException.class, () -> generator(config).generate());
            assertTrue(Thread.currentThread().isInterrupted());
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    void stagingCleanupDeletesOnlyControlledFiles() throws Exception {
        Path output = temporaryDirectory.resolve("out");
        Path staging = temporaryDirectory.resolve("staging");
        Path manifest = temporaryDirectory.resolve("manifest.csv");
        Files.createDirectories(staging);
        Files.writeString(staging.resolve(".invoice-generator-old.xml.tmp"), "old", StandardCharsets.UTF_8);
        Files.writeString(staging.resolve("user-file.tmp"), "keep", StandardCharsets.UTF_8);

        generator(config(output, staging, manifest, false, ReleaseMode.BURST, 0)).generate();

        assertFalse(Files.exists(staging.resolve(".invoice-generator-old.xml.tmp")));
        assertEquals("keep", Files.readString(staging.resolve("user-file.tmp"), StandardCharsets.UTF_8));
    }

    private InvoiceGenerator generator(InvoiceGeneratorConfig config) {
        return new InvoiceGenerator(config, new InvoiceGenerationPlanner(), new InvoiceXmlWriter(), FIXED_CLOCK);
    }

    private static InvoiceGeneratorConfig config(
            Path output,
            Path staging,
            Path manifest,
            boolean overwrite,
            ReleaseMode releaseMode,
            long delayMs) {
        Properties properties = org.unibl.etf.invoice.generator.config.InvoiceGeneratorConfigTest.defaults();
        properties.setProperty(InvoiceGeneratorConfig.OUTPUT_DIRECTORY_KEY, output.toString());
        properties.setProperty(InvoiceGeneratorConfig.STAGING_DIRECTORY_KEY, staging.toString());
        properties.setProperty(InvoiceGeneratorConfig.MANIFEST_PATH_KEY, manifest.toString());
        properties.setProperty(InvoiceGeneratorConfig.OVERWRITE_KEY, String.valueOf(overwrite));
        properties.setProperty(InvoiceGeneratorConfig.RELEASE_MODE_KEY, releaseMode.name());
        properties.setProperty(InvoiceGeneratorConfig.RELEASE_DELAY_MS_KEY, String.valueOf(delayMs));
        return new InvoiceGeneratorConfig(properties);
    }

    private static List<Path> xmlFiles(Path output) throws Exception {
        try (var stream = Files.list(output)) {
            return stream.filter(path -> path.getFileName().toString().endsWith(".xml")).toList();
        }
    }

    private static long manifestDataRows(Path manifest) throws Exception {
        return Files.readAllLines(manifest, StandardCharsets.UTF_8).stream()
                .filter(line -> !line.startsWith("#"))
                .skip(1)
                .count();
    }
}
