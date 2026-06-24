package org.unibl.etf.invoice.generator;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.unibl.etf.invoice.common.model.Invoice;
import org.unibl.etf.invoice.common.model.ValidationResult;
import org.unibl.etf.invoice.generator.config.InvoiceGeneratorConfig;
import org.unibl.etf.invoice.generator.config.InvoiceGeneratorConfigTest;
import org.unibl.etf.invoice.generator.model.InvoiceScenario;
import org.unibl.etf.invoice.generator.planning.InvoiceGenerationPlan;
import org.unibl.etf.invoice.generator.planning.InvoiceGenerationPlanner;
import org.unibl.etf.invoice.generator.xml.InvoiceXmlWriter;
import org.unibl.etf.invoice.parser.xml.InvoiceXmlParser;
import org.unibl.etf.invoice.parser.xml.InvoiceXmlParsingException;
import org.unibl.etf.invoice.validator.InvoiceValidator;

class InvoiceGeneratorCompatibilityTest {
    private static final Clock FIXED_CLOCK = Clock.fixed(Instant.parse("2026-06-21T10:15:30Z"), ZoneOffset.UTC);

    @Test
    void representativeGeneratedInvoicesParseAndValidateAsExpected() throws Exception {
        Assumptions.assumeTrue(Boolean.getBoolean("generator.compatibility.tests"));
        InvoiceGenerationPlan plan = new InvoiceGenerationPlanner()
                .plan(new InvoiceGeneratorConfig(InvoiceGeneratorConfigTest.defaults()), FIXED_CLOCK);
        InvoiceXmlWriter writer = new InvoiceXmlWriter();
        InvoiceXmlParser parser = new InvoiceXmlParser();
        InvoiceValidator validator = new InvoiceValidator(FIXED_CLOCK);

        for (InvoiceScenario scenario : InvoiceScenario.values()) {
            plan.getFileSpecs().stream()
                    .filter(spec -> spec.getScenario() == scenario)
                    .findFirst()
                    .ifPresent(spec -> {
                        try {
                            if (scenario == InvoiceScenario.MALFORMED_XML) {
                                assertThrowsParsing(parser, spec.getMalformedBytes());
                                return;
                            }
                            ByteArrayOutputStream output = new ByteArrayOutputStream();
                            writer.write(spec.getInvoice().orElseThrow(), output);
                            Invoice parsed = parser.parse(output.toByteArray());
                            ValidationResult result = validator.validate(parsed);
                            if (spec.getExpectedValidatorResult().equals("VALID")) {
                                assertTrue(result.isValid(), () -> spec.getScenario() + " errors=" + result.getErrors());
                            } else if (spec.getExpectedValidatorResult().equals("INVALID")) {
                                assertFalse(result.isValid(), () -> spec.getScenario() + " should be invalid");
                            }
                        } catch (Exception e) {
                            throw new AssertionError(e);
                        }
                    });
        }

        String originalId = plan.getFileSpecs().stream()
                .filter(spec -> spec.getScenario() == InvoiceScenario.DUPLICATE_ID)
                .findFirst()
                .orElseThrow()
                .getDuplicateOf()
                .orElseThrow();
        String duplicateId = plan.getFileSpecs().stream()
                .filter(spec -> spec.getScenario() == InvoiceScenario.DUPLICATE_ID)
                .findFirst()
                .orElseThrow()
                .getInvoiceId()
                .orElseThrow();
        assertTrue(originalId.equals(duplicateId));
    }

    private static void assertThrowsParsing(InvoiceXmlParser parser, byte[] bytes) {
        try {
            parser.parse(bytes);
            throw new AssertionError("Expected parser rejection");
        } catch (InvoiceXmlParsingException expected) {
            assertTrue(expected.getMessage().contains("Malformed")
                    || expected.getMessage().contains("Invalid quantity"));
        }
    }
}
