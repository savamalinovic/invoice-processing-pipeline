package org.unibl.etf.invoice.parser.tools;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.unibl.etf.invoice.common.model.Client;
import org.unibl.etf.invoice.common.model.Invoice;
import org.unibl.etf.invoice.common.model.InvoiceItem;
import org.unibl.etf.invoice.common.model.ValidationResult;
import org.unibl.etf.invoice.parser.config.ParserConfig;
import org.unibl.etf.invoice.parser.rmi.ValidatorClientException;
import org.unibl.etf.invoice.parser.rmi.ValidatorRmiClient;

public final class ValidatorRmiSmokeApplication {
    private static final Logger LOGGER = LoggerFactory.getLogger(ValidatorRmiSmokeApplication.class);
    private static final String SMOKE_INVOICE_ID = "INV-RMI-SMOKE-001";

    private ValidatorRmiSmokeApplication() {
    }

    public static void main(String[] args) {
        try {
            LOGGER.info("Validator RMI smoke test starting invoiceId={}", SMOKE_INVOICE_ID);
            ParserConfig config = new ParserConfig();
            ValidatorRmiClient client = new ValidatorRmiClient(config);
            ValidationResult result = client.validate(createSmokeInvoice());
            LOGGER.info("Validator RMI smoke test completed invoiceId={} valid={}", SMOKE_INVOICE_ID, result.isValid());

            System.out.println("valid=" + result.isValid());
            System.out.println("errors=" + result.getErrors());
            System.out.println("validatorTimestamp=" + result.getValidatorTimestamp());
        } catch (ValidatorClientException e) {
            LOGGER.error("Validator RMI smoke test failed invoiceId={} message={}", SMOKE_INVOICE_ID, e.getMessage());
            System.exit(1);
        } catch (RuntimeException e) {
            LOGGER.error("Validator RMI smoke test failed invoiceId={}", SMOKE_INVOICE_ID, e);
            System.exit(1);
        }
    }

    private static Invoice createSmokeInvoice() {
        return new Invoice(
                SMOKE_INVOICE_ID,
                new Client("ETF", "1234567891012", "fakture@etf.com"),
                LocalDate.now(Clock.systemUTC()),
                "BAM",
                List.of(new InvoiceItem("Smoke test item", BigDecimal.ONE, new BigDecimal("100.00"))),
                null,
                null);
    }
}
