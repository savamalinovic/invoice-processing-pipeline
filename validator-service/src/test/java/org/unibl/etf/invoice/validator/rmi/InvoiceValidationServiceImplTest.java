package org.unibl.etf.invoice.validator.rmi;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.math.BigDecimal;
import java.rmi.RemoteException;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.unibl.etf.invoice.common.model.Client;
import org.unibl.etf.invoice.common.model.Invoice;
import org.unibl.etf.invoice.common.model.InvoiceItem;
import org.unibl.etf.invoice.common.model.RateSource;
import org.unibl.etf.invoice.common.model.ValidationResult;
import org.unibl.etf.invoice.validator.InvoiceValidator;

class InvoiceValidationServiceImplTest {

    @Test
    void delegatesValidInvoiceToInvoiceValidator() throws RemoteException {
        Invoice invoice = validInvoice();
        ValidationResult expected = new ValidationResult(true, List.of(), "2026-06-21T10:15:30Z");
        RecordingInvoiceValidator validator = new RecordingInvoiceValidator(expected);
        InvoiceValidationServiceImpl service = new InvoiceValidationServiceImpl(validator);

        ValidationResult actual = service.validate(invoice);

        assertSame(invoice, validator.getReceivedInvoice());
        assertEquals(expected, actual);
    }

    @Test
    void handlesNullInvoiceConsistentlyWithInvoiceValidator() throws RemoteException {
        ValidationResult expected = new ValidationResult(
                false,
                List.of("Invoice must not be null"),
                "2026-06-21T10:15:30Z");
        RecordingInvoiceValidator validator = new RecordingInvoiceValidator(expected);
        InvoiceValidationServiceImpl service = new InvoiceValidationServiceImpl(validator);

        ValidationResult actual = service.validate(null);

        assertSame(null, validator.getReceivedInvoice());
        assertEquals(expected, actual);
    }

    @Test
    void containsNoSeparateValidationBehavior() throws RemoteException {
        Invoice invalidInvoice = validInvoice();
        invalidInvoice.setCurrency("invalid");
        ValidationResult expected = new ValidationResult(true, List.of("delegate-only result"), "custom-time");
        RecordingInvoiceValidator validator = new RecordingInvoiceValidator(expected);
        InvoiceValidationServiceImpl service = new InvoiceValidationServiceImpl(validator);

        ValidationResult actual = service.validate(invalidInvoice);

        assertEquals(expected, actual);
    }

    private static Invoice validInvoice() {
        return new Invoice(
                "INV-001",
                new Client("Example Client", "1234567890123", "client@example.com"),
                LocalDate.of(2026, 6, 21),
                "BAM",
                List.of(new InvoiceItem("Software license", new BigDecimal("2.00"), new BigDecimal("50.00"))),
                new BigDecimal("321.45"),
                RateSource.API);
    }

    private static final class RecordingInvoiceValidator extends InvoiceValidator {
        private final ValidationResult result;
        private Invoice receivedInvoice;

        private RecordingInvoiceValidator(ValidationResult result) {
            super(Clock.systemUTC());
            this.result = result;
        }

        @Override
        public ValidationResult validate(Invoice invoice) {
            this.receivedInvoice = invoice;
            return result;
        }

        private Invoice getReceivedInvoice() {
            return receivedInvoice;
        }
    }
}
