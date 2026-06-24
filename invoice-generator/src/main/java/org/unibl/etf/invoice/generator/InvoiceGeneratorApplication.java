package org.unibl.etf.invoice.generator;

import java.time.Clock;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.unibl.etf.invoice.generator.config.InvoiceGeneratorConfig;
import org.unibl.etf.invoice.generator.planning.InvoiceGenerationPlanner;
import org.unibl.etf.invoice.generator.xml.InvoiceXmlWriter;

public final class InvoiceGeneratorApplication {
    private static final Logger LOGGER = LoggerFactory.getLogger(InvoiceGeneratorApplication.class);

    private InvoiceGeneratorApplication() {
    }

    public static void main(String[] args) throws InvoiceGenerationException {
        try {
            InvoiceGeneratorConfig config = new InvoiceGeneratorConfig();
            LOGGER.info("Invoice generator configuration loaded config={}", config);
            InvoiceGenerator generator = new InvoiceGenerator(
                    config,
                    new InvoiceGenerationPlanner(),
                    new InvoiceXmlWriter(),
                    Clock.systemUTC());
            InvoiceGenerationResult result = generator.generate();
            LOGGER.info("Invoice generator run completed result={}", result);
        } catch (IllegalArgumentException | IllegalStateException e) {
            LOGGER.error("Invoice generator configuration failure", e);
            throw e;
        } catch (InvoiceGenerationException e) {
            LOGGER.error("Invoice generator failed", e);
            throw e;
        }
    }
}
