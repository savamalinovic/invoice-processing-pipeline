package org.unibl.etf.invoice.parser.tools;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;

import org.unibl.etf.invoice.common.model.Client;
import org.unibl.etf.invoice.common.model.Invoice;
import org.unibl.etf.invoice.common.model.InvoiceItem;
import org.unibl.etf.invoice.common.model.ValidationResult;
import org.unibl.etf.invoice.parser.config.ParserConfig;
import org.unibl.etf.invoice.parser.rmi.ValidatorClientException;
import org.unibl.etf.invoice.parser.rmi.ValidatorRmiClient;

public final class ValidatorRmiSmokeApplication {
    private ValidatorRmiSmokeApplication() {
    }

    public static void main(String[] args) {
        try {
            ParserConfig config = new ParserConfig();
            ValidatorRmiClient client = new ValidatorRmiClient(config);
            ValidationResult result = client.validate(createSmokeInvoice());

            System.out.println("valid=" + result.isValid());
            System.out.println("errors=" + result.getErrors());
            System.out.println("validatorTimestamp=" + result.getValidatorTimestamp());
        } catch (ValidatorClientException | RuntimeException e) {
            System.err.println("Validator RMI smoke test failed: " + e.getMessage());
            e.printStackTrace(System.err);
            System.exit(1);
        }
    }

    private static Invoice createSmokeInvoice() {
        return new Invoice(
                "INV-RMI-SMOKE-001",
                new Client("ETF", "1234567891012", "fakture@etf.com"),
                LocalDate.now(Clock.systemUTC()),
                "BAM",
                List.of(new InvoiceItem("Smoke test item", BigDecimal.ONE, new BigDecimal("100.00"))),
                null,
                null);
    }
}
