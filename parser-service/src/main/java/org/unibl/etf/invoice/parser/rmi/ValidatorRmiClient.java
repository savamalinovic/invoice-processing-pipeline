package org.unibl.etf.invoice.parser.rmi;

import java.rmi.NotBoundException;
import java.rmi.RemoteException;
import java.rmi.registry.LocateRegistry;
import java.rmi.registry.Registry;
import java.util.Objects;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.unibl.etf.invoice.common.model.Invoice;
import org.unibl.etf.invoice.common.model.ValidationResult;
import org.unibl.etf.invoice.common.rmi.InvoiceValidationService;
import org.unibl.etf.invoice.parser.config.ParserConfig;
import org.unibl.etf.invoice.parser.validation.InvoiceValidationClient;

public class ValidatorRmiClient implements InvoiceValidationClient {
    private static final Logger LOGGER = LoggerFactory.getLogger(ValidatorRmiClient.class);
    private static final String NULL_INVOICE_ID = "<null>";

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

    @Override
    public ValidationResult validate(Invoice invoice) throws ValidatorClientException {
        String invoiceId = invoiceId(invoice);
        InvoiceValidationService service = lookupService(invoiceId);

        try {
            LOGGER.debug(
                    "Validator RMI validation call beginning host={} port={} serviceName={} invoiceId={}",
                    host,
                    port,
                    serviceName,
                    invoiceId);
            ValidationResult result = service.validate(invoice);
            LOGGER.debug(
                    "Validator RMI validation call completed host={} port={} serviceName={} invoiceId={} valid={}",
                    host,
                    port,
                    serviceName,
                    invoiceId,
                    result == null ? null : result.isValid());
            return result;
        } catch (RemoteException e) {
            LOGGER.warn(
                    "Validator RMI validation call failed host={} port={} serviceName={} invoiceId={}",
                    host,
                    port,
                    serviceName,
                    invoiceId,
                    e);
            throw new ValidatorClientException(
                    "Failed to call Validator RMI service at " + host + ":" + port + "/" + serviceName,
                    e);
        }
    }

    private InvoiceValidationService lookupService(String invoiceId) throws ValidatorClientException {
        try {
            LOGGER.debug(
                    "Validator RMI lookup beginning host={} port={} serviceName={} invoiceId={}",
                    host,
                    port,
                    serviceName,
                    invoiceId);
            Registry registry = LocateRegistry.getRegistry(host, port);
            return (InvoiceValidationService) registry.lookup(serviceName);
        } catch (RemoteException | NotBoundException e) {
            LOGGER.warn(
                    "Validator RMI lookup failed host={} port={} serviceName={} invoiceId={}",
                    host,
                    port,
                    serviceName,
                    invoiceId,
                    e);
            throw new ValidatorClientException(
                    "Failed to call Validator RMI service at " + host + ":" + port + "/" + serviceName,
                    e);
        }
    }

    private static String invoiceId(Invoice invoice) {
        if (invoice == null || invoice.getId() == null || invoice.getId().isBlank()) {
            return NULL_INVOICE_ID;
        }
        return invoice.getId();
    }
}
