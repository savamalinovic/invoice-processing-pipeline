package org.unibl.etf.invoice.validator;

import java.rmi.NotBoundException;
import java.rmi.RemoteException;
import java.rmi.registry.LocateRegistry;
import java.rmi.registry.Registry;
import java.rmi.server.ExportException;
import java.rmi.server.UnicastRemoteObject;
import java.util.concurrent.CountDownLatch;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.unibl.etf.invoice.common.rmi.InvoiceValidationService;
import org.unibl.etf.invoice.validator.config.ValidatorConfig;
import org.unibl.etf.invoice.validator.rmi.InvoiceValidationServiceImpl;

public final class ValidatorApplication {
    private static final Logger LOGGER = LoggerFactory.getLogger(ValidatorApplication.class);

    private ValidatorApplication() {
    }

    public static void main(String[] args) {
        LOGGER.info("Validator service startup beginning");
        try {
            start();
        } catch (Exception e) {
            LOGGER.error("Validator service startup failure", e);
            System.exit(1);
        }
    }

    private static void start() throws RemoteException, InterruptedException {
        ValidatorConfig config = new ValidatorConfig();
        LOGGER.info(
                "Validator service configuration registryPort={} serviceName={} serverHostname={}",
                config.getRegistryPort(),
                config.getServiceName(),
                config.getServerHostname());
        System.setProperty("java.rmi.server.hostname", config.getServerHostname());

        InvoiceValidator validator = new InvoiceValidator();
        InvoiceValidationServiceImpl service = new InvoiceValidationServiceImpl(validator);
        InvoiceValidationService stub = (InvoiceValidationService) UnicastRemoteObject.exportObject(service, 0);
        RegistryStatus registryStatus = getOrCreateRegistry(config.getRegistryPort());
        Registry registry = registryStatus.registry;
        CountDownLatch keepAlive = new CountDownLatch(1);

        if (registryStatus.created) {
            LOGGER.info("RMI registry created registryPort={}", config.getRegistryPort());
        } else {
            LOGGER.info("Existing RMI registry reused registryPort={}", config.getRegistryPort());
        }

        registry.rebind(config.getServiceName(), stub);
        LOGGER.info(
                "Validator RMI service bound registryPort={} serviceName={} serverHostname={}",
                config.getRegistryPort(),
                config.getServiceName(),
                config.getServerHostname());

        Runtime.getRuntime().addShutdownHook(new Thread(
                () -> shutdown(registry, config.getServiceName(), service),
                "validator-service-shutdown"));

        keepAlive.await();
    }

    private static RegistryStatus getOrCreateRegistry(int port) throws RemoteException {
        try {
            return new RegistryStatus(LocateRegistry.createRegistry(port), true);
        } catch (ExportException e) {
            Registry registry = LocateRegistry.getRegistry(port);
            registry.list();
            return new RegistryStatus(registry, false);
        }
    }

    private static void shutdown(Registry registry, String serviceName, InvoiceValidationServiceImpl service) {
        LOGGER.info("Validator service graceful shutdown beginning serviceName={}", serviceName);
        boolean unbound = false;
        boolean unexported = false;

        try {
            registry.unbind(serviceName);
            unbound = true;
        } catch (RemoteException | NotBoundException e) {
            LOGGER.error("Unexpected shutdown cleanup failure while unbinding Validator RMI service serviceName={}",
                    serviceName,
                    e);
        }

        try {
            UnicastRemoteObject.unexportObject(service, true);
            unexported = true;
        } catch (RemoteException e) {
            LOGGER.error("Unexpected shutdown cleanup failure while unexporting Validator RMI service serviceName={}",
                    serviceName,
                    e);
        }

        if (unbound && unexported) {
            LOGGER.info("Validator RMI service unbound and remote object unexported serviceName={}", serviceName);
        }
        LOGGER.info("Validator service shutdown completed serviceName={}", serviceName);
    }

    private static final class RegistryStatus {
        private final Registry registry;
        private final boolean created;

        private RegistryStatus(Registry registry, boolean created) {
            this.registry = registry;
            this.created = created;
        }
    }
}
