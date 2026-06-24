package org.unibl.etf.invoice.generator.planning;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Random;

import org.unibl.etf.invoice.common.model.Client;
import org.unibl.etf.invoice.common.model.Invoice;
import org.unibl.etf.invoice.common.model.InvoiceItem;
import org.unibl.etf.invoice.generator.config.InvoiceGeneratorConfig;
import org.unibl.etf.invoice.generator.model.InvoiceScenario;
import org.unibl.etf.invoice.generator.planning.InvoiceGenerationPlan.FileSpec;

public final class InvoiceGenerationPlanner {
    private static final List<String> SUPPORTED_CURRENCIES = List.of("BAM", "EUR", "USD", "CHF", "GBP");
    private static final List<String> CLIENT_NAMES = List.of(
            "ETF Računovodstvo",
            "Banja Luka Čelik",
            "Mostar Špedicija",
            "Sarajevo Žito",
            "Trebinje Đak",
            "Prijedor Softver",
            "Bijeljina Elektronika",
            "Doboj Servis",
            "Gradiška Logistika",
            "Tuzla Projekt");
    private static final List<String> ITEM_DESCRIPTIONS = List.of(
            "Softverska licenca",
            "Tehnička podrška",
            "Mrežna oprema",
            "Analiza podataka",
            "Obuka korisnika",
            "Servis računara",
            "Konsultantski rad",
            "Mjesečno održavanje");
    private static final List<BigDecimal> AUTO_BAM_TOTALS = decimalList(
            "42.50", "100.00", "100.0", "9.99", "75.25", "88.80", "19.95");
    private static final List<BigDecimal> AUTO_FOREIGN_TOTALS = decimalList(
            "3.50", "5.00", "7.25", "9.10", "12.00");
    private static final List<BigDecimal> PENDING_BAM_TOTALS = decimalList(
            "100.01", "125.00", "250.75", "499.99", "875.30", "1500.00");
    private static final List<BigDecimal> PENDING_FOREIGN_TOTALS = decimalList(
            "1200.00", "2500.50", "7750.00", "15000.00", "42000.00");
    private static final List<InvoiceScenario> INVALID_SCENARIOS = List.of(
            InvoiceScenario.INVALID_JIB,
            InvoiceScenario.INVALID_FUTURE_DATE,
            InvoiceScenario.INVALID_OLD_DATE,
            InvoiceScenario.INVALID_EMAIL,
            InvoiceScenario.INVALID_EMPTY_ITEMS,
            InvoiceScenario.INVALID_QUANTITY_ZERO,
            InvoiceScenario.INVALID_QUANTITY_NEGATIVE,
            InvoiceScenario.INVALID_UNIT_PRICE_ZERO,
            InvoiceScenario.INVALID_UNIT_PRICE_NEGATIVE,
            InvoiceScenario.INVALID_TOTAL_ZERO,
            InvoiceScenario.INVALID_TOTAL_TOO_LARGE,
            InvoiceScenario.INVALID_CURRENCY);

    public InvoiceGenerationPlan plan(InvoiceGeneratorConfig config, Clock clock) {
        Objects.requireNonNull(config, "config must not be null");
        Objects.requireNonNull(clock, "clock must not be null");

        Random random = new Random(config.getSeed());
        LocalDate today = LocalDate.now(clock);
        List<FileSpec> specs = new ArrayList<>(config.getTotalFileCount());
        List<FileSpec> duplicateCandidates = new ArrayList<>();
        int sequence = 1;
        int uniqueIndex = 1;

        for (int i = 0; i < config.getAutoApprovalCount(); i++) {
            InvoiceScenario scenario = i % 2 == 0 ? InvoiceScenario.VALID_AUTO_BAM : InvoiceScenario.VALID_AUTO_FOREIGN;
            FileSpec spec = validSpec(sequence++, uniqueIndex++, config, random, today, scenario, i);
            specs.add(spec);
            duplicateCandidates.add(spec);
        }
        for (int i = 0; i < config.getPendingApprovalCount(); i++) {
            InvoiceScenario scenario = i % 2 == 0
                    ? InvoiceScenario.VALID_PENDING_BAM
                    : InvoiceScenario.VALID_PENDING_FOREIGN;
            FileSpec spec = validSpec(sequence++, uniqueIndex++, config, random, today, scenario, i);
            specs.add(spec);
            duplicateCandidates.add(spec);
        }
        for (int i = 0; i < config.getInvalidCount(); i++) {
            InvoiceScenario scenario = INVALID_SCENARIOS.get(i % INVALID_SCENARIOS.size());
            specs.add(invalidSpec(sequence++, uniqueIndex++, config, random, today, scenario, i));
        }

        for (int i = 0; i < config.getDuplicateFileCount(); i++) {
            FileSpec original = duplicateCandidates.get(i % duplicateCandidates.size());
            specs.add(duplicateSpec(sequence++, config, original, i));
        }

        for (int i = 0; i < config.getMalformedFileCount(); i++) {
            specs.add(malformedSpec(sequence++, config, i));
        }

        return new InvoiceGenerationPlan(specs);
    }

    private static FileSpec validSpec(
            int sequence,
            int uniqueIndex,
            InvoiceGeneratorConfig config,
            Random random,
            LocalDate today,
            InvoiceScenario scenario,
            int scenarioIndex) {
        String currency = scenario == InvoiceScenario.VALID_AUTO_BAM || scenario == InvoiceScenario.VALID_PENDING_BAM
                ? "BAM"
                : foreignCurrency(scenarioIndex / 2);
        BigDecimal total = switch (scenario) {
            case VALID_AUTO_BAM -> AUTO_BAM_TOTALS.get(scenarioIndex % AUTO_BAM_TOTALS.size());
            case VALID_AUTO_FOREIGN -> AUTO_FOREIGN_TOTALS.get(scenarioIndex % AUTO_FOREIGN_TOTALS.size());
            case VALID_PENDING_BAM -> PENDING_BAM_TOTALS.get(scenarioIndex % PENDING_BAM_TOTALS.size());
            case VALID_PENDING_FOREIGN -> PENDING_FOREIGN_TOTALS.get(scenarioIndex % PENDING_FOREIGN_TOTALS.size());
            default -> throw new IllegalArgumentException("Unsupported valid scenario: " + scenario);
        };
        Invoice invoice = invoice(
                config,
                uniqueIndex,
                validClient(config, scenarioIndex % CLIENT_NAMES.size()),
                today.minusDays(1 + random.nextInt(180)),
                currency,
                itemsFor(total, scenarioIndex));
        assertThresholdIntent(scenario, total);
        return FileSpec.invoiceFile(
                sequence,
                fileName(config, sequence),
                invoice,
                scenario,
                true,
                null,
                "VALID",
                approvalPath(scenario),
                total,
                notesForValidScenario(scenario));
    }

    private static FileSpec invalidSpec(
            int sequence,
            int uniqueIndex,
            InvoiceGeneratorConfig config,
            Random random,
            LocalDate today,
            InvoiceScenario scenario,
            int scenarioIndex) {
        Client client = validClient(config, (scenarioIndex + 3) % CLIENT_NAMES.size());
        LocalDate date = today.minusDays(2 + random.nextInt(120));
        String currency = "BAM";
        List<InvoiceItem> items = itemsFor(new BigDecimal("45.00"), scenarioIndex);
        String notes = "Validator-invalid fixture isolates " + scenario;

        switch (scenario) {
            case INVALID_JIB -> client.setJib(config.getClientJibPrefix() + "BAD");
            case INVALID_FUTURE_DATE -> date = today.plusDays(5);
            case INVALID_OLD_DATE -> date = today.minusDays(366);
            case INVALID_EMAIL -> client.setEmail("client.example.invalid");
            case INVALID_EMPTY_ITEMS -> items = List.of();
            case INVALID_QUANTITY_ZERO -> items = List.of(new InvoiceItem(description(scenarioIndex), BigDecimal.ZERO, new BigDecimal("10.00")));
            case INVALID_QUANTITY_NEGATIVE -> items = List.of(new InvoiceItem(description(scenarioIndex), new BigDecimal("-1.00"), new BigDecimal("10.00")));
            case INVALID_UNIT_PRICE_ZERO, INVALID_TOTAL_ZERO ->
                    items = List.of(new InvoiceItem(description(scenarioIndex), new BigDecimal("1.00"), BigDecimal.ZERO));
            case INVALID_UNIT_PRICE_NEGATIVE ->
                    items = List.of(new InvoiceItem(description(scenarioIndex), new BigDecimal("2.00"), new BigDecimal("-10.00")));
            case INVALID_TOTAL_TOO_LARGE ->
                    items = List.of(new InvoiceItem(description(scenarioIndex), BigDecimal.ONE, new BigDecimal("1000000")));
            case INVALID_CURRENCY -> currency = "RSD";
            default -> throw new IllegalArgumentException("Unsupported invalid scenario: " + scenario);
        }

        Invoice invoice = invoice(config, uniqueIndex, client, date, currency, items);
        return FileSpec.invoiceFile(
                sequence,
                fileName(config, sequence),
                invoice,
                scenario,
                true,
                null,
                "INVALID",
                "NOT_APPLICABLE",
                totalOf(items),
                notes);
    }

    private static FileSpec duplicateSpec(int sequence, InvoiceGeneratorConfig config, FileSpec original, int index) {
        return FileSpec.invoiceFile(
                sequence,
                fileName(config, sequence),
                copyInvoice(original.getInvoice().orElseThrow()),
                InvoiceScenario.DUPLICATE_ID,
                false,
                original.getInvoiceId().orElseThrow(),
                "VALID",
                original.getExpectedApprovalPath(),
                original.getSourceTotal().orElse(null),
                "Duplicate file " + (index + 1) + " intentionally reuses earlier invoice ID");
    }

    private static FileSpec malformedSpec(int sequence, InvoiceGeneratorConfig config, int index) {
        String content = index % 2 == 0
                ? "<?xml version=\"1.0\" encoding=\"UTF-8\"?><invoice><id>MALFORMED-" + (index + 1) + "</id>"
                : "<?xml version=\"1.0\" encoding=\"UTF-8\"?><invoice><id>MALFORMED-" + (index + 1)
                        + "</id><items><item><quantity>not-a-number</quantity></item></items></invoice>";
        return FileSpec.malformedFile(
                sequence,
                fileName(config, sequence),
                FileSpec.malformedText(content),
                index % 2 == 0 ? "Truncated XML fixture" : "Malformed numeric text fixture");
    }

    private static Invoice invoice(
            InvoiceGeneratorConfig config,
            int uniqueIndex,
            Client client,
            LocalDate date,
            String currency,
            List<InvoiceItem> items) {
        return new Invoice(
                config.getInvoiceIdPrefix() + "%06d".formatted(uniqueIndex),
                client,
                date,
                currency,
                items,
                null,
                null);
    }

    private static Client validClient(InvoiceGeneratorConfig config, int clientIndex) {
        String jib = jib(config.getClientJibPrefix(), clientIndex);
        String emailLocal = "client" + "%02d".formatted(clientIndex + 1);
        return new Client(
                CLIENT_NAMES.get(clientIndex % CLIENT_NAMES.size()),
                jib,
                emailLocal + "@example.test");
    }

    private static String jib(String prefix, int clientIndex) {
        int suffixLength = 13 - prefix.length();
        int boundedIndex = clientIndex % (int) Math.pow(10, suffixLength);
        return prefix + ("%0" + suffixLength + "d").formatted(boundedIndex);
    }

    private static List<InvoiceItem> itemsFor(BigDecimal total, int scenarioIndex) {
        if (scenarioIndex % 3 == 0) {
            BigDecimal first = total.divide(new BigDecimal("2"));
            BigDecimal second = total.subtract(first);
            return List.of(
                    new InvoiceItem(description(scenarioIndex), BigDecimal.ONE, first),
                    new InvoiceItem(description(scenarioIndex + 1), BigDecimal.ONE, second));
        }
        return List.of(new InvoiceItem(description(scenarioIndex), BigDecimal.ONE, total));
    }

    private static BigDecimal totalOf(List<InvoiceItem> items) {
        BigDecimal total = BigDecimal.ZERO;
        for (InvoiceItem item : items) {
            if (item.getQuantity() != null && item.getUnitPrice() != null) {
                total = total.add(item.getQuantity().multiply(item.getUnitPrice()));
            }
        }
        return total;
    }

    private static String foreignCurrency(int index) {
        return SUPPORTED_CURRENCIES.get(1 + index % (SUPPORTED_CURRENCIES.size() - 1));
    }

    private static String description(int index) {
        return ITEM_DESCRIPTIONS.get(index % ITEM_DESCRIPTIONS.size());
    }

    private static String fileName(InvoiceGeneratorConfig config, int sequence) {
        return config.getFilePrefix() + "%03d".formatted(sequence) + ".xml";
    }

    private static String approvalPath(InvoiceScenario scenario) {
        return switch (scenario) {
            case VALID_AUTO_BAM -> "AUTO_APPROVED";
            case VALID_AUTO_FOREIGN -> "AUTO_APPROVED_IF_ENRICHMENT_HEALTHY_AND_RATE_POSITIVE";
            case VALID_PENDING_BAM -> "PENDING_APPROVAL";
            case VALID_PENDING_FOREIGN -> "PENDING_APPROVAL_IF_ENRICHMENT_HEALTHY_AND_RATE_POSITIVE";
            default -> "NOT_APPLICABLE";
        };
    }

    private static String notesForValidScenario(InvoiceScenario scenario) {
        return switch (scenario) {
            case VALID_AUTO_BAM -> "BAM total is at or below default approval threshold";
            case VALID_AUTO_FOREIGN -> "Small foreign total; approval expectation depends on healthy enrichment";
            case VALID_PENDING_BAM -> "BAM total is above default approval threshold";
            case VALID_PENDING_FOREIGN -> "Large foreign total; approval expectation depends on healthy enrichment";
            default -> "";
        };
    }

    private static void assertThresholdIntent(InvoiceScenario scenario, BigDecimal total) {
        BigDecimal threshold = new BigDecimal("100.00");
        if (scenario == InvoiceScenario.VALID_AUTO_BAM && total.compareTo(threshold) > 0) {
            throw new IllegalStateException("Auto BAM total exceeds threshold: " + total);
        }
        if (scenario == InvoiceScenario.VALID_PENDING_BAM && total.compareTo(threshold) <= 0) {
            throw new IllegalStateException("Pending BAM total does not exceed threshold: " + total);
        }
        if (total.compareTo(BigDecimal.ZERO) <= 0 || total.compareTo(new BigDecimal("1000000")) >= 0) {
            throw new IllegalStateException("Valid scenario total outside validator range: " + total);
        }
    }

    private static Invoice copyInvoice(Invoice invoice) {
        Client client = invoice.getClient();
        Client clientCopy = client == null ? null : new Client(client.getName(), client.getJib(), client.getEmail());
        List<InvoiceItem> itemCopies = invoice.getItems().stream()
                .map(item -> new InvoiceItem(item.getDescription(), item.getQuantity(), item.getUnitPrice()))
                .toList();
        return new Invoice(
                invoice.getId(),
                clientCopy,
                invoice.getDate(),
                invoice.getCurrency(),
                itemCopies,
                invoice.getTotalBam(),
                invoice.getRateSource());
    }

    private static List<BigDecimal> decimalList(String... values) {
        List<BigDecimal> decimals = new ArrayList<>(values.length);
        for (String value : values) {
            decimals.add(new BigDecimal(value));
        }
        return List.copyOf(decimals);
    }
}
