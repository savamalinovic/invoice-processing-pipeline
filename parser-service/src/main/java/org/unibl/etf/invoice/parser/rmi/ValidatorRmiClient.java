package org.unibl.etf.invoice.parser.rmi;

import java.rmi.NotBoundException;
import java.rmi.RemoteException;
import java.rmi.registry.LocateRegistry;
import java.rmi.registry.Registry;
import java.util.Objects;

import org.unibl.etf.invoice.common.model.Invoice;
import org.unibl.etf.invoice.common.model.ValidationResult;
import org.unibl.etf.invoice.common.rmi.InvoiceValidationService;
import org.unibl.etf.invoice.parser.config.ParserConfig;

public class ValidatorRmiClient {
    private final String host;
    private final int port;
    private final String serviceName;

    public ValidatorRmiClient(ParserConfig config) {
        this(config.getValidatorRmiHost(), config.getValidatorRmiPort(), config.getValidatorRmiServiceName());
    }

    public ValidatorRmiClient(String host, int port, String serviceName) {
        this.host = Objects.requireNonNull(host, "host must not be null");
        this.port = port;
        this.serviceName = Objects.requireNonNull(serviceName, "serviceName must not be null");
    }

    public ValidationResult validate(Invoice invoice) throws ValidatorClientException {
        try {
            Registry registry = LocateRegistry.getRegistry(host, port);
            InvoiceValidationService service = (InvoiceValidationService) registry.lookup(serviceName);
            return service.validate(invoice);
        } catch (RemoteException | NotBoundException e) {
            throw new ValidatorClientException(
                    "Failed to call Validator RMI service at " + host + ":" + port + "/" + serviceName,
                    e);
        }
    }
}
