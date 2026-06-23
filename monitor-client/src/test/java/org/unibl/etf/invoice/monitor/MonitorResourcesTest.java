package org.unibl.etf.invoice.monitor;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;

class MonitorResourcesTest {
    @Test
    void fxmlAndCssResourcesExistAndReferenceController() throws Exception {
        String fxml = resourceText("/org/unibl/etf/invoice/monitor/ui/monitor-view.fxml");
        String css = resourceText("/org/unibl/etf/invoice/monitor/ui/monitor.css");

        assertTrue(fxml.contains("fx:controller=\"org.unibl.etf.invoice.monitor.ui.MonitorController\""));
        assertTrue(fxml.contains("fx:id=\"notificationTable\""));
        assertTrue(fxml.contains("fx:id=\"clearButton\""));
        assertTrue(fxml.contains("Invoice ID"));
        assertTrue(fxml.contains("Client name"));
        assertTrue(fxml.contains("Total BAM"));
        assertTrue(fxml.contains("Notification timestamp"));
        assertTrue(fxml.contains("Received timestamp"));
        assertTrue(css.contains(".approved-status-cell"));
        assertTrue(css.contains(".clear-button"));
    }

    @Test
    void javafxPluginMainClassIsConfiguredAndForbiddenDependenciesAreAbsent() throws Exception {
        String pom = java.nio.file.Files.readString(java.nio.file.Path.of("pom.xml"), StandardCharsets.UTF_8);

        assertTrue(pom.contains("<mainClass>org.unibl.etf.invoice.monitor.MonitorClientApplication</mainClass>"));
        assertTrue(pom.contains("<artifactId>javafx-controls</artifactId>"));
        assertTrue(pom.contains("<artifactId>javafx-fxml</artifactId>"));
        assertTrue(!pom.contains("<artifactId>jedis</artifactId>"));
        assertTrue(!pom.contains("<artifactId>amqp-client</artifactId>"));
        assertTrue(!pom.contains("spring"));
        assertTrue(!pom.contains("testfx"));
        assertTrue(!pom.contains("controlsfx"));
    }

    private static String resourceText(String resource) throws Exception {
        try (java.io.InputStream input = MonitorResourcesTest.class.getResourceAsStream(resource)) {
            assertNotNull(input);
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
