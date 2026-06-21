package org.unibl.etf.invoice.validator;

import java.rmi.NotBoundException;
import java.rmi.RemoteException;
import java.rmi.registry.LocateRegistry;
import java.rmi.registry.Registry;
import java.rmi.server.ExportException;
import java.rmi.server.UnicastRemoteObject;
import java.util.concurrent.CountDownLatch;

import org.unibl.etf.invoice.common.rmi.InvoiceValidationService;
import org.unibl.etf.invoice.validator.config.ValidatorConfig;
import org.unibl.etf.invoice.validator.rmi.InvoiceValidationServiceImpl;

public final class ValidatorApplication {
    private ValidatorApplication() {
    }

    public static void main(String[] args) {
        try {
            start();
        } catch (Exception e) {
            System.err.println("Validator service failed to start: " + e.getMessage());
            e.printStackTrace(System.err);
            System.exit(1);
        }
    }

    private static void start() throws RemoteException, InterruptedException {
        ValidatorConfig config = new ValidatorConfig();
        System.setProperty("java.rmi.server.hostname", config.getServerHostname());

        InvoiceValidator validator = new InvoiceValidator();
        InvoiceValidationServiceImpl service = new InvoiceValidationServiceImpl(validator);
        InvoiceValidationService stub = (InvoiceValidationService) UnicastRemoteObject.exportObject(service, 0);
        Registry registry = getOrCreateRegistry(config.getRegistryPort());
        CountDownLatch keepAlive = new CountDownLatch(1);

        registry.rebind(config.getServiceName(), stub);
        Runtime.getRuntime().addShutdownHook(new Thread(
                () -> shutdown(registry, config.getServiceName(), service),
                "validator-service-shutdown"));

        System.out.println("Validator RMI service started on registry port "
                + config.getRegistryPort()
                + " with service name "
                + config.getServiceName()
                + " and server hostname "
                + config.getServerHostname()
                + ".");

        keepAlive.await();
    }

    private static Registry getOrCreateRegistry(int port) throws RemoteException {
        try {
            return LocateRegistry.createRegistry(port);
        } catch (ExportException e) {
            Registry registry = LocateRegistry.getRegistry(port);
            registry.list();
            return registry;
        }
    }

    private static void shutdown(Registry registry, String serviceName, InvoiceValidationServiceImpl service) {
        try {
            registry.unbind(serviceName);
        } catch (RemoteException | NotBoundException e) {
            System.err.println("Validator RMI service could not be unbound cleanly: " + e.getMessage());
        }

        try {
            UnicastRemoteObject.unexportObject(service, true);
        } catch (RemoteException e) {
            System.err.println("Validator RMI service could not be unexported cleanly: " + e.getMessage());
        }

        System.out.println("Validator RMI service stopped.");
    }
}
