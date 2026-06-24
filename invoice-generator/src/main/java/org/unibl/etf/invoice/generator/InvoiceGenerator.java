package org.unibl.etf.invoice.generator;

import static java.nio.file.StandardCopyOption.ATOMIC_MOVE;
import static java.nio.file.StandardCopyOption.REPLACE_EXISTING;
import static java.nio.file.StandardOpenOption.CREATE;
import static java.nio.file.StandardOpenOption.TRUNCATE_EXISTING;
import static java.nio.file.StandardOpenOption.WRITE;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.unibl.etf.invoice.generator.config.InvoiceGeneratorConfig;
import org.unibl.etf.invoice.generator.config.ReleaseMode;
import org.unibl.etf.invoice.generator.model.InvoiceScenario;
import org.unibl.etf.invoice.generator.planning.InvoiceGenerationPlan;
import org.unibl.etf.invoice.generator.planning.InvoiceGenerationPlan.FileSpec;
import org.unibl.etf.invoice.generator.planning.InvoiceGenerationPlanner;
import org.unibl.etf.invoice.generator.xml.InvoiceXmlWriter;
import org.unibl.etf.invoice.generator.xml.InvoiceXmlWritingException;

public final class InvoiceGenerator {
    private static final Logger LOGGER = LoggerFactory.getLogger(InvoiceGenerator.class);
    private static final String STAGING_PREFIX = ".invoice-generator-";
    private static final String STAGING_SUFFIX = ".tmp";
    private static final String MANIFEST_TEMP_SUFFIX = ".tmp";

    private final InvoiceGeneratorConfig config;
    private final InvoiceGenerationPlanner planner;
    private final InvoiceXmlWriter xmlWriter;
    private final Clock clock;

    public InvoiceGenerator(
            InvoiceGeneratorConfig config,
            InvoiceGenerationPlanner planner,
            InvoiceXmlWriter xmlWriter,
            Clock clock) {
        this.config = Objects.requireNonNull(config, "config must not be null");
        this.planner = Objects.requireNonNull(planner, "planner must not be null");
        this.xmlWriter = Objects.requireNonNull(xmlWriter, "xmlWriter must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    public InvoiceGenerationResult generate() throws InvoiceGenerationException {
        Instant startedAt = clock.instant();
        LOGGER.info("Invoice generation started outputDirectory={} stagingDirectory={} manifestPath={}",
                config.getOutputDirectory(),
                config.getStagingDirectory(),
                config.getManifestPath());
        if (config.isOverwrite()) {
            LOGGER.warn("Invoice generator overwrite enabled; only current-plan targets may be replaced");
        }

        InvoiceGenerationPlan plan = planner.plan(config, clock);
        validatePlanCounts(plan);
        LOGGER.info(
                "Invoice generation scenario summary unique={} auto={} pending={} invalid={} duplicateFiles={} malformedFiles={}",
                config.getUniqueInvoiceCount(),
                config.getAutoApprovalCount(),
                config.getPendingApprovalCount(),
                config.getInvalidCount(),
                config.getDuplicateFileCount(),
                config.getMalformedFileCount());

        List<StagedFile> stagedFiles = new ArrayList<>(plan.getFileSpecs().size());
        Path manifestTemp = manifestTempPath();
        int published = 0;
        try {
            setupDirectories();
            if (config.isCleanStagingOnStart()) {
                cleanControlledStagingFiles();
            }
            preflightTargets(plan);
            stagedFiles = stageFiles(plan);
            LOGGER.info("Invoice generation staging completed fileCount={}", stagedFiles.size());
            writeManifestTemp(plan, manifestTemp);
            LOGGER.info("Invoice generator manifest written tempPath={}", manifestTemp);
            published = publishFiles(stagedFiles);
            publishManifest(manifestTemp);
            cleanupStagedFiles(stagedFiles);
            Instant finishedAt = clock.instant();
            InvoiceGenerationResult result = new InvoiceGenerationResult(
                    plan.getFileSpecs().size(),
                    config.getUniqueInvoiceCount(),
                    config.getAutoApprovalCount(),
                    config.getPendingApprovalCount(),
                    config.getInvalidCount(),
                    config.getDuplicateFileCount(),
                    config.getMalformedFileCount(),
                    config.getOutputDirectory(),
                    config.getManifestPath(),
                    Duration.between(startedAt, finishedAt));
            LOGGER.info("Invoice generation completed result={}", result);
            return result;
        } catch (InvoiceGenerationException e) {
            logPartialFailure(e, published);
            throw e;
        } catch (IOException | RuntimeException e) {
            InvoiceGenerationException wrapped = new InvoiceGenerationException("Invoice generation failed", e);
            logPartialFailure(wrapped, published);
            throw wrapped;
        }
    }

    private void setupDirectories() throws IOException {
        Files.createDirectories(config.getOutputDirectory());
        Files.createDirectories(config.getStagingDirectory());
        Path manifestParent = config.getManifestPath().getParent();
        if (manifestParent != null) {
            Files.createDirectories(manifestParent);
        }
        requireDirectory(config.getOutputDirectory(), "output");
        requireDirectory(config.getStagingDirectory(), "staging");
    }

    private void cleanControlledStagingFiles() throws InvoiceGenerationException {
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(
                config.getStagingDirectory(),
                STAGING_PREFIX + "*" + STAGING_SUFFIX)) {
            for (Path path : stream) {
                if (Files.isSymbolicLink(path)) {
                    LOGGER.warn("Skipping generator staging cleanup for symbolic link path={}", path);
                    continue;
                }
                if (Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
                    Files.deleteIfExists(path);
                    LOGGER.debug("Cleaned generator staging file path={}", path);
                }
            }
        } catch (IOException e) {
            LOGGER.warn("Generator staging cleanup issue stagingDirectory={}", config.getStagingDirectory(), e);
            throw new InvoiceGenerationException("Could not clean generator staging files safely", e);
        }
    }

    private void preflightTargets(InvoiceGenerationPlan plan) throws InvoiceGenerationException {
        Set<Path> targetPaths = new HashSet<>();
        for (FileSpec spec : plan.getFileSpecs()) {
            Path target = targetPath(spec);
            if (!targetPaths.add(target)) {
                throw new InvoiceGenerationException("Duplicate target path in generation plan: " + target);
            }
            if (!config.isOverwrite() && Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
                LOGGER.error("Invoice generator target collision path={}", target);
                throw new InvoiceGenerationException("Target XML file already exists: " + target);
            }
        }
        if (!config.isOverwrite() && Files.exists(config.getManifestPath(), LinkOption.NOFOLLOW_LINKS)) {
            LOGGER.error("Invoice generator manifest collision path={}", config.getManifestPath());
            throw new InvoiceGenerationException("Manifest file already exists: " + config.getManifestPath());
        }
    }

    private List<StagedFile> stageFiles(InvoiceGenerationPlan plan) throws InvoiceGenerationException {
        List<StagedFile> stagedFiles = new ArrayList<>(plan.getFileSpecs().size());
        for (FileSpec spec : plan.getFileSpecs()) {
            Path stagingPath = stagingPath(spec);
            try {
                if (spec.getScenario() == InvoiceScenario.MALFORMED_XML) {
                    writeBytes(stagingPath, spec.getMalformedBytes());
                } else {
                    writeInvoice(stagingPath, spec);
                }
                stagedFiles.add(new StagedFile(spec, stagingPath, targetPath(spec)));
                LOGGER.debug("Generated invoice fileName={} invoiceId={} scenario={} sourceTotal={}",
                        spec.getFileName(),
                        spec.getInvoiceId().orElse(""),
                        spec.getScenario(),
                        spec.getSourceTotal().map(Object::toString).orElse(""));
            } catch (IOException | InvoiceXmlWritingException e) {
                LOGGER.error("Invoice XML generation failure fileName={}", spec.getFileName(), e);
                throw new InvoiceGenerationException("Could not stage generated file: " + spec.getFileName(), e);
            }
        }
        return stagedFiles;
    }

    private void writeInvoice(Path stagingPath, FileSpec spec) throws IOException, InvoiceXmlWritingException {
        try (FileChannel channel = FileChannel.open(stagingPath, CREATE, TRUNCATE_EXISTING, WRITE);
                OutputStream output = Channels.newOutputStream(channel)) {
            xmlWriter.write(spec.getInvoice().orElseThrow(), output);
            output.flush();
            channel.force(true);
        }
    }

    private static void writeBytes(Path stagingPath, byte[] bytes) throws IOException {
        try (FileChannel channel = FileChannel.open(stagingPath, CREATE, TRUNCATE_EXISTING, WRITE);
                OutputStream output = Channels.newOutputStream(channel)) {
            output.write(bytes);
            output.flush();
            channel.force(true);
        }
    }

    private void writeManifestTemp(InvoiceGenerationPlan plan, Path manifestTemp) throws InvoiceGenerationException {
        try (BufferedWriter writer = Files.newBufferedWriter(
                manifestTemp,
                StandardCharsets.UTF_8,
                CREATE,
                TRUNCATE_EXISTING,
                WRITE)) {
            writer.write("# totalFiles," + plan.getFileSpecs().size());
            writer.newLine();
            writer.write("# uniqueInvoiceIds," + config.getUniqueInvoiceCount());
            writer.newLine();
            writer.write("# validAutoCount," + config.getAutoApprovalCount());
            writer.newLine();
            writer.write("# validPendingCount," + config.getPendingApprovalCount());
            writer.newLine();
            writer.write("# invalidCount," + config.getInvalidCount());
            writer.newLine();
            writer.write("# duplicateFileCount," + config.getDuplicateFileCount());
            writer.newLine();
            writer.write("# malformedFileCount," + config.getMalformedFileCount());
            writer.newLine();
            writer.write("sequence,fileName,invoiceId,scenario,uniqueInvoice,duplicateOf,"
                    + "expectedParserResult,expectedValidatorResult,expectedApprovalPath,currency,sourceTotal,notes");
            writer.newLine();
            for (FileSpec spec : plan.getFileSpecs()) {
                writer.write(csvRow(spec));
                writer.newLine();
            }
        } catch (IOException e) {
            LOGGER.error("Invoice generator manifest failure path={}", manifestTemp, e);
            throw new InvoiceGenerationException("Could not write manifest: " + manifestTemp, e);
        }
    }

    private int publishFiles(List<StagedFile> stagedFiles) throws InvoiceGenerationException {
        LOGGER.info("Invoice generation publication started mode={} fileCount={}", config.getReleaseMode(), stagedFiles.size());
        int published = 0;
        for (StagedFile stagedFile : stagedFiles) {
            move(stagedFile.stagingPath(), stagedFile.targetPath(), config.isOverwrite());
            published++;
            LOGGER.debug("Released generated file fileName={} target={}",
                    stagedFile.spec().getFileName(),
                    stagedFile.targetPath());
            if (config.getReleaseMode() == ReleaseMode.PACED && config.getReleaseDelayMs() > 0
                    && published < stagedFiles.size()) {
                sleepPacedDelay();
            }
        }
        LOGGER.info("Invoice generation publication completed publishedFileCount={}", published);
        return published;
    }

    private void publishManifest(Path manifestTemp) throws InvoiceGenerationException {
        move(manifestTemp, config.getManifestPath(), config.isOverwrite());
        LOGGER.info("Invoice generator manifest published path={}", config.getManifestPath());
    }

    private void move(Path source, Path target, boolean replace) throws InvoiceGenerationException {
        try {
            if (replace) {
                Files.move(source, target, ATOMIC_MOVE, REPLACE_EXISTING);
            } else {
                Files.move(source, target, ATOMIC_MOVE);
            }
        } catch (AtomicMoveNotSupportedException e) {
            LOGGER.warn("Atomic move unsupported source={} target={}", source, target);
            try {
                if (replace) {
                    Files.move(source, target, REPLACE_EXISTING);
                } else {
                    Files.move(source, target);
                }
                LOGGER.debug("Atomic-move fallback used source={} target={}", source, target);
            } catch (IOException fallbackFailure) {
                throw new InvoiceGenerationException("Could not move generated file to target: " + target, fallbackFailure);
            }
        } catch (IOException e) {
            throw new InvoiceGenerationException("Could not move generated file to target: " + target, e);
        }
    }

    private void sleepPacedDelay() throws InvoiceGenerationException {
        try {
            Thread.sleep(config.getReleaseDelayMs());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new InvoiceGenerationException("Interrupted during paced invoice release", e);
        }
    }

    private void cleanupStagedFiles(List<StagedFile> stagedFiles) {
        for (StagedFile stagedFile : stagedFiles) {
            try {
                Files.deleteIfExists(stagedFile.stagingPath());
            } catch (IOException e) {
                LOGGER.warn("Generator staging cleanup issue path={}", stagedFile.stagingPath(), e);
            }
        }
    }

    private void validatePlanCounts(InvoiceGenerationPlan plan) throws InvoiceGenerationException {
        if (plan.getFileSpecs().size() != config.getTotalFileCount()) {
            throw new InvoiceGenerationException("Generation plan file count does not match configuration");
        }
        if (plan.uniqueInvoiceCount() != config.getUniqueInvoiceCount()) {
            throw new InvoiceGenerationException("Generation plan unique invoice count does not match configuration");
        }
    }

    private void requireDirectory(Path path, String label) throws IOException {
        if (!Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Generator " + label + " path is not a directory: " + path);
        }
    }

    private Path stagingPath(FileSpec spec) {
        return config.getStagingDirectory().resolve(STAGING_PREFIX + spec.getFileName() + STAGING_SUFFIX);
    }

    private Path targetPath(FileSpec spec) {
        return config.getOutputDirectory().resolve(spec.getFileName());
    }

    private Path manifestTempPath() {
        Path fileName = config.getManifestPath().getFileName();
        return config.getManifestPath().resolveSibling(STAGING_PREFIX + fileName + MANIFEST_TEMP_SUFFIX);
    }

    private static String csvRow(FileSpec spec) {
        return String.join(
                ",",
                csv(String.valueOf(spec.getSequence())),
                csv(spec.getFileName()),
                csv(spec.getInvoiceId().orElse("")),
                csv(spec.getScenario().name()),
                csv(String.valueOf(spec.isUniqueInvoice())),
                csv(spec.getDuplicateOf().orElse("")),
                csv(spec.getExpectedParserResult()),
                csv(spec.getExpectedValidatorResult()),
                csv(spec.getExpectedApprovalPath()),
                csv(spec.getCurrency().orElse("")),
                csv(spec.getSourceTotal().map(Object::toString).orElse("")),
                csv(spec.getNotes()));
    }

    private static String csv(String value) {
        String safe = value == null ? "" : value;
        boolean quote = safe.contains(",") || safe.contains("\"") || safe.contains("\n") || safe.contains("\r");
        String escaped = safe.replace("\"", "\"\"");
        return quote ? "\"" + escaped + "\"" : escaped;
    }

    private static void logPartialFailure(InvoiceGenerationException e, int published) {
        if (published > 0) {
            LOGGER.error("Invoice generation partial publication publishedFileCount={}", published, e);
        } else {
            LOGGER.error("Invoice generation failed before publication", e);
        }
    }

    private record StagedFile(FileSpec spec, Path stagingPath, Path targetPath) {
    }
}
