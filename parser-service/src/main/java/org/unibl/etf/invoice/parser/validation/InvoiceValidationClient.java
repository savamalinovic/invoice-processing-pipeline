package org.unibl.etf.invoice.parser.validation;

import org.unibl.etf.invoice.common.model.Invoice;
import org.unibl.etf.invoice.common.model.ValidationResult;
import org.unibl.etf.invoice.parser.rmi.ValidatorClientException;

@FunctionalInterface
public interface InvoiceValidationClient {
    ValidationResult validate(Invoice invoice) throws ValidatorClientException;
}
