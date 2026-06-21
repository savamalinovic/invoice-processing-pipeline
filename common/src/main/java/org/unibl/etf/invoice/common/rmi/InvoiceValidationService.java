package org.unibl.etf.invoice.common.rmi;

import java.rmi.Remote;
import java.rmi.RemoteException;

import org.unibl.etf.invoice.common.model.Invoice;
import org.unibl.etf.invoice.common.model.ValidationResult;

public interface InvoiceValidationService extends Remote {
    ValidationResult validate(Invoice invoice) throws RemoteException;
}
