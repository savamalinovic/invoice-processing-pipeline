package org.unibl.etf.invoice.approvalclient.ui;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;

class ApprovalClientResourceTest {
    @Test
    void fxmlAndStylesheetResourcesExistWithExpectedControllerAndFxIds() throws IOException {
        String fxml = resourceText("/org/unibl/etf/invoice/approvalclient/ui/approval-client-view.fxml");
        String css = resourceText("/org/unibl/etf/invoice/approvalclient/ui/approval-client.css");

        assertTrue(fxml.contains("fx:controller=\"org.unibl.etf.invoice.approvalclient.ui.ApprovalClientController\""));
        assertTrue(fxml.contains("fx:id=\"pendingTable\""));
        assertTrue(fxml.contains("fx:id=\"approveButton\""));
        assertTrue(fxml.contains("fx:id=\"rejectButton\""));
        assertTrue(fxml.contains("fx:id=\"rejectionReasonTextArea\""));
        assertTrue(css.contains(".app-header"));
        assertTrue(css.contains(".approve-button"));
        assertTrue(css.contains(".reject-button"));
    }

    @Test
    void javafxPluginIsConfiguredForApplicationMainClass() throws IOException {
        String pom = java.nio.file.Files.readString(
                java.nio.file.Path.of("pom.xml"),
                StandardCharsets.UTF_8);

        assertTrue(pom.contains("<artifactId>javafx-maven-plugin</artifactId>"));
        assertTrue(pom.contains("<mainClass>org.unibl.etf.invoice.approvalclient.ApprovalClientApplication</mainClass>"));
    }

    private static String resourceText(String resourceName) throws IOException {
        assertNotNull(ApprovalClientResourceTest.class.getResource(resourceName));
        try (var input = ApprovalClientResourceTest.class.getResourceAsStream(resourceName)) {
            assertNotNull(input);
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
