package org.unibl.etf.invoice.parser.rmi;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.ServerSocket;
import java.rmi.NotBoundException;
import java.rmi.RemoteException;
import java.rmi.registry.LocateRegistry;
import java.rmi.registry.Registry;
import java.rmi.server.UnicastRemoteObject;
import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.unibl.etf.invoice.common.model.Client;
import org.unibl.etf.invoice.common.model.Invoice;
import org.unibl.etf.invoice.common.model.InvoiceItem;
import org.unibl.etf.invoice.common.model.RateSource;
import org.unibl.etf.invoice.common.model.ValidationResult;
import org.unibl.etf.invoice.common.rmi.InvoiceValidationService;

class ValidatorRmiClientTest {
    private static final String HOST = "127.0.0.1";
    private static final String SERVICE_NAME = "TestInvoiceValidationService";

    private Registry registry;
    private FakeInvoiceValidationService service;
    private int port;
    private boolean bound;

    @AfterEach
    void cleanup() throws Exception {
        if (registry != null && bound) {
            try {
                registry.unbind(SERVICE_NAME);
            } catch (NotBoundException ignored) {
                // Service was already unbound by the test.
            }
        }
        if (service != null) {
            UnicastRemoteObject.unexportObject(service, true);
        }
        if (registry != null) {
            UnicastRemoteObject.unexportObject(registry, true);
        }
    }

    @Test
    void invokesBoundValidationServiceAcrossRmiBoundary() throws Exception {
        startRegistry();
        ValidationResult expected = new ValidationResult(true, List.of(), "2026-06-21T10:15:30Z");
        service = new FakeInvoiceValidationService(expected);
        InvoiceValidationService stub = (InvoiceValidationService) UnicastRemoteObject.exportObject(service, 0);
        registry.bind(SERVICE_NAME, stub);
        bound = true;
        Invoice invoice = sampleInvoice();
        ValidatorRmiClient client = new ValidatorRmiClient(HOST, port, SERVICE_NAME);

        ValidationResult actual = client.validate(invoice);

        assertEquals(expected, actual);
        assertNotNull(service.getReceivedInvoice());
        assertEquals(invoice, service.getReceivedInvoice());
        assertTrue(service.getReceivedInvoice() != invoice, "RMI should pass a deserialized copy across the boundary");
    }

    @Test
    void unboundServiceNameProducesValidatorClientExceptionWithCauseChain() throws Exception {
        startRegistry();
        ValidatorRmiClient client = new ValidatorRmiClient(HOST, port, "MissingService");

        ValidatorClientException exception = assertThrows(
                ValidatorClientException.class,
                () -> client.validate(sampleInvoice()));

        assertTrue(exception.getMessage().contains(HOST));
        assertTrue(exception.getMessage().contains(String.valueOf(port)));
        assertTrue(exception.getMessage().contains("MissingService"));
        assertInstanceOf(NotBoundException.class, exception.getCause());
    }

    private void startRegistry() throws RemoteException, IOException {
        port = availablePort();
        registry = LocateRegistry.createRegistry(port);
    }

    private static int availablePort() throws IOException {
        try (ServerSocket socket = new ServerSocket(0)) {
            socket.setReuseAddress(true);
            return socket.getLocalPort();
        }
    }

    private static Invoice sampleInvoice() {
        return new Invoice(
                "INV-PARSER-RMI-001",
                new Client("ETF", "1234567891012", "fakture@etf.com"),
                LocalDate.of(2026, 6, 21),
                "BAM",
                List.of(new InvoiceItem("RMI item", BigDecimal.ONE, new BigDecimal("100.00"))),
                null,
                RateSource.API);
    }

    private static final class FakeInvoiceValidationService implements InvoiceValidationService {
        private final ValidationResult result;
        private Invoice receivedInvoice;

        private FakeInvoiceValidationService(ValidationResult result) {
            this.result = result;
        }

        @Override
        public ValidationResult validate(Invoice invoice) throws RemoteException {
            receivedInvoice = invoice;
            return result;
        }

        private Invoice getReceivedInvoice() {
            return receivedInvoice;
        }
    }
}
