package org.unibl.etf.invoice.validator.rmi;

import java.rmi.RemoteException;
import java.util.Objects;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.unibl.etf.invoice.common.model.Invoice;
import org.unibl.etf.invoice.common.model.ValidationResult;
import org.unibl.etf.invoice.common.rmi.InvoiceValidationService;
import org.unibl.etf.invoice.validator.InvoiceValidator;

public class InvoiceValidationServiceImpl implements InvoiceValidationService {
    private static final Logger LOGGER = LoggerFactory.getLogger(InvoiceValidationServiceImpl.class);
    private static final String NULL_INVOICE_ID = "<null>";

    private final InvoiceValidator validator;

    public InvoiceValidationServiceImpl(InvoiceValidator validator) {
        this.validator = Objects.requireNonNull(validator, "validator must not be null");
    }

    @Override
    public ValidationResult validate(Invoice invoice) throws RemoteException {
        String invoiceId = invoiceId(invoice);
        LOGGER.info("invoiceId={} event=VALIDATION_STARTED", invoiceId);

        try {
            ValidationResult result = validator.validate(invoice);
            LOGGER.info(
                    "invoiceId={} event=VALIDATION_COMPLETED valid={} errorCount={} validatorTimestamp={}",
                    invoiceId,
                    result == null ? null : result.isValid(),
                    result == null ? null : result.getErrors().size(),
                    result == null ? null : result.getValidatorTimestamp());
            return result;
        } catch (RuntimeException e) {
            LOGGER.error("invoiceId={} event=VALIDATION_FAILED", invoiceId, e);
            throw e;
        }
    }

    private static String invoiceId(Invoice invoice) {
        if (invoice == null || invoice.getId() == null || invoice.getId().isBlank()) {
            return NULL_INVOICE_ID;
        }
        return invoice.getId();
    }
}
