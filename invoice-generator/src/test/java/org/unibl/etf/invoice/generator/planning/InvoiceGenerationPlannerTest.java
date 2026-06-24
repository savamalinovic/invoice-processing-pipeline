package org.unibl.etf.invoice.generator.planning;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.unibl.etf.invoice.common.model.Invoice;
import org.unibl.etf.invoice.common.model.InvoiceItem;
import org.unibl.etf.invoice.generator.config.InvoiceGeneratorConfig;
import org.unibl.etf.invoice.generator.config.InvoiceGeneratorConfigTest;
import org.unibl.etf.invoice.generator.model.InvoiceScenario;
import org.unibl.etf.invoice.generator.planning.InvoiceGenerationPlan.FileSpec;

class InvoiceGenerationPlannerTest {
    private static final Clock FIXED_CLOCK = Clock.fixed(Instant.parse("2026-06-21T10:15:30Z"), ZoneOffset.UTC);
    private static final LocalDate TODAY = LocalDate.of(2026, 6, 21);

    private final InvoiceGenerationPlanner planner = new InvoiceGenerationPlanner();

    @Test
    void defaultPlanHasExpectedCountsAndUniqueNames() {
        InvoiceGenerationPlan plan = planner.plan(config(), FIXED_CLOCK);

        assertEquals(107, plan.getFileSpecs().size());
        assertEquals(100, plan.uniqueInvoiceCount());
        assertEquals(107, plan.getFileSpecs().stream().map(FileSpec::getFileName).collect(Collectors.toSet()).size());
        assertEquals(100, uniqueInvoiceIds(plan).size());

        Map<InvoiceScenario, Long> counts = scenarioCounts(plan);
        assertEquals(28, counts.get(InvoiceScenario.VALID_AUTO_BAM));
        assertEquals(27, counts.get(InvoiceScenario.VALID_AUTO_FOREIGN));
        assertEquals(13, counts.get(InvoiceScenario.VALID_PENDING_BAM));
        assertEquals(12, counts.get(InvoiceScenario.VALID_PENDING_FOREIGN));
        assertEquals(5, counts.get(InvoiceScenario.DUPLICATE_ID));
        assertEquals(2, counts.get(InvoiceScenario.MALFORMED_XML));
    }

    @Test
    void sameSeedAndClockProduceSamePlanAndChangedSeedChangesData() {
        InvoiceGenerationPlan first = planner.plan(config(), FIXED_CLOCK);
        InvoiceGenerationPlan second = planner.plan(config(), FIXED_CLOCK);

        assertEquals(first.getFileSpecs().toString(), second.getFileSpecs().toString());

        java.util.Properties properties = InvoiceGeneratorConfigTest.defaults();
        properties.setProperty(InvoiceGeneratorConfig.SEED_KEY, "202606");
        InvoiceGenerationPlan changed = planner.plan(new InvoiceGeneratorConfig(properties), FIXED_CLOCK);

        Invoice firstInvoice = first.getFileSpecs().get(0).getInvoice().orElseThrow();
        Invoice changedInvoice = changed.getFileSpecs().get(0).getInvoice().orElseThrow();
        assertNotEquals(firstInvoice.getDate(), changedInvoice.getDate());
        assertEquals(scenarioCounts(first), scenarioCounts(changed));
    }

    @Test
    void duplicateFilesReferenceEarlierValidInvoiceIdsAndMalformedFilesAreNotUnique() {
        InvoiceGenerationPlan plan = planner.plan(config(), FIXED_CLOCK);
        Set<String> earlierUniqueIds = new java.util.HashSet<>();

        for (FileSpec spec : plan.getFileSpecs()) {
            if (spec.getScenario() == InvoiceScenario.DUPLICATE_ID) {
                assertTrue(earlierUniqueIds.contains(spec.getDuplicateOf().orElseThrow()));
                assertTrue(spec.getInvoiceId().isPresent());
            }
            if (spec.isUniqueInvoice()) {
                earlierUniqueIds.add(spec.getInvoiceId().orElseThrow());
            }
            if (spec.getScenario() == InvoiceScenario.MALFORMED_XML) {
                assertTrue(spec.getInvoiceId().isEmpty());
                assertTrue(spec.getInvoice().isEmpty());
            }
        }
    }

    @Test
    void validScenariosRepresentCurrenciesDatesClientsAndThresholds() {
        InvoiceGenerationPlan plan = planner.plan(config(), FIXED_CLOCK);

        Set<String> currencies = plan.getFileSpecs().stream()
                .filter(FileSpec::isUniqueInvoice)
                .map(FileSpec::getCurrency)
                .flatMap(java.util.Optional::stream)
                .collect(Collectors.toSet());
        assertEquals(Set.of("BAM", "EUR", "USD", "CHF", "GBP", "RSD"), currencies);

        Map<String, Long> validJibCounts = plan.getFileSpecs().stream()
                .filter(spec -> spec.getExpectedValidatorResult().equals("VALID"))
                .map(spec -> spec.getInvoice().orElseThrow().getClient().getJib())
                .collect(Collectors.groupingBy(Function.identity(), Collectors.counting()));
        assertTrue(validJibCounts.values().stream().anyMatch(count -> count > 1));

        assertTrue(plan.getFileSpecs().stream()
                .filter(spec -> spec.getScenario() == InvoiceScenario.VALID_AUTO_BAM)
                .map(spec -> spec.getSourceTotal().orElseThrow())
                .allMatch(total -> total.compareTo(new BigDecimal("100.00")) <= 0));
        assertTrue(plan.getFileSpecs().stream()
                .filter(spec -> spec.getScenario() == InvoiceScenario.VALID_AUTO_BAM)
                .anyMatch(spec -> spec.getSourceTotal().orElseThrow().compareTo(new BigDecimal("100.00")) == 0));
        assertTrue(plan.getFileSpecs().stream()
                .filter(spec -> spec.getScenario() == InvoiceScenario.VALID_PENDING_BAM)
                .map(spec -> spec.getSourceTotal().orElseThrow())
                .allMatch(total -> total.compareTo(new BigDecimal("100.00")) > 0));

        assertTrue(plan.getFileSpecs().stream()
                .filter(FileSpec::isUniqueInvoice)
                .filter(spec -> spec.getExpectedValidatorResult().equals("VALID"))
                .map(spec -> spec.getInvoice().orElseThrow())
                .allMatch(invoice -> !invoice.getDate().isAfter(TODAY)
                        && !invoice.getDate().isBefore(TODAY.minusDays(365))));
    }

    @Test
    void invalidScenariosCoverValidatorRulesAndTotals() {
        InvoiceGenerationPlan plan = planner.plan(config(), FIXED_CLOCK);
        Set<InvoiceScenario> invalidScenarios = plan.getFileSpecs().stream()
                .filter(spec -> spec.getExpectedValidatorResult().equals("INVALID"))
                .map(FileSpec::getScenario)
                .collect(Collectors.toSet());

        assertTrue(invalidScenarios.contains(InvoiceScenario.INVALID_JIB));
        assertTrue(invalidScenarios.contains(InvoiceScenario.INVALID_FUTURE_DATE));
        assertTrue(invalidScenarios.contains(InvoiceScenario.INVALID_OLD_DATE));
        assertTrue(invalidScenarios.contains(InvoiceScenario.INVALID_EMAIL));
        assertTrue(invalidScenarios.contains(InvoiceScenario.INVALID_EMPTY_ITEMS));
        assertTrue(invalidScenarios.contains(InvoiceScenario.INVALID_QUANTITY_ZERO));
        assertTrue(invalidScenarios.contains(InvoiceScenario.INVALID_QUANTITY_NEGATIVE));
        assertTrue(invalidScenarios.contains(InvoiceScenario.INVALID_UNIT_PRICE_ZERO));
        assertTrue(invalidScenarios.contains(InvoiceScenario.INVALID_UNIT_PRICE_NEGATIVE));
        assertTrue(invalidScenarios.contains(InvoiceScenario.INVALID_TOTAL_ZERO));
        assertTrue(invalidScenarios.contains(InvoiceScenario.INVALID_TOTAL_TOO_LARGE));
        assertTrue(invalidScenarios.contains(InvoiceScenario.INVALID_CURRENCY));

        assertTrue(plan.getFileSpecs().stream()
                .filter(spec -> spec.getScenario() == InvoiceScenario.INVALID_FUTURE_DATE)
                .map(spec -> spec.getInvoice().orElseThrow().getDate())
                .allMatch(date -> date.isAfter(TODAY)));
        assertTrue(plan.getFileSpecs().stream()
                .filter(spec -> spec.getScenario() == InvoiceScenario.INVALID_OLD_DATE)
                .map(spec -> spec.getInvoice().orElseThrow().getDate())
                .allMatch(date -> date.isBefore(TODAY.minusDays(365))));
        assertTrue(plan.getFileSpecs().stream()
                .filter(spec -> spec.getScenario() != InvoiceScenario.INVALID_TOTAL_TOO_LARGE)
                .map(spec -> spec.getSourceTotal().orElse(BigDecimal.ZERO))
                .allMatch(total -> total.compareTo(new BigDecimal("1000000")) < 0));
    }

    @Test
    void lineTotalsAgreeWithSourceTotals() {
        InvoiceGenerationPlan plan = planner.plan(config(), FIXED_CLOCK);

        for (FileSpec spec : plan.getFileSpecs()) {
            if (spec.getInvoice().isEmpty()) {
                continue;
            }
            BigDecimal calculated = BigDecimal.ZERO;
            for (InvoiceItem item : spec.getInvoice().orElseThrow().getItems()) {
                calculated = calculated.add(item.getQuantity().multiply(item.getUnitPrice()));
            }
            assertEquals(0, calculated.compareTo(spec.getSourceTotal().orElse(BigDecimal.ZERO)));
        }
    }

    private static InvoiceGeneratorConfig config() {
        return new InvoiceGeneratorConfig(InvoiceGeneratorConfigTest.defaults());
    }

    private static Set<String> uniqueInvoiceIds(InvoiceGenerationPlan plan) {
        return plan.getFileSpecs().stream()
                .filter(FileSpec::isUniqueInvoice)
                .map(spec -> spec.getInvoiceId().orElseThrow())
                .collect(Collectors.toSet());
    }

    private static Map<InvoiceScenario, Long> scenarioCounts(InvoiceGenerationPlan plan) {
        return plan.getFileSpecs().stream()
                .collect(Collectors.groupingBy(FileSpec::getScenario, Collectors.counting()));
    }
}
