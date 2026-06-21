package org.unibl.etf.invoice.validator.rmi;

import java.rmi.RemoteException;
import java.util.Objects;

import org.unibl.etf.invoice.common.model.Invoice;
import org.unibl.etf.invoice.common.model.ValidationResult;
import org.unibl.etf.invoice.common.rmi.InvoiceValidationService;
import org.unibl.etf.invoice.validator.InvoiceValidator;

public class InvoiceValidationServiceImpl implements InvoiceValidationService {
    private final InvoiceValidator validator;

    public InvoiceValidationServiceImpl(InvoiceValidator validator) {
        this.validator = Objects.requireNonNull(validator, "validator must not be null");
    }

    @Override
    public ValidationResult validate(Invoice invoice) throws RemoteException {
        return validator.validate(invoice);
    }
}
