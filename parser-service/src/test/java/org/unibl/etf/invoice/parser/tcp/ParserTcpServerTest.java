package org.unibl.etf.invoice.parser.tcp;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.unibl.etf.invoice.common.tcp.InvoiceAckStatus;
import org.unibl.etf.invoice.common.tcp.InvoiceAcknowledgment;
import org.unibl.etf.invoice.common.tcp.InvoiceAcknowledgmentCodec;
import org.unibl.etf.invoice.common.tcp.InvoiceFrameException;
import org.unibl.etf.invoice.common.tcp.InvoiceTransferFrame;
import org.unibl.etf.invoice.common.tcp.InvoiceTransferFrameCodec;

class ParserTcpServerTest {
    private static final String HOST = "127.0.0.1";
    private static final int MAX_FILENAME_BYTES = 1024;
    private static final int MAX_XML_BYTES = 1024 * 1024;
    private static final int SOCKET_TIMEOUT_MS = 3000;

    private final InvoiceTransferFrameCodec frameCodec = new InvoiceTransferFrameCodec(
            MAX_FILENAME_BYTES,
            MAX_XML_BYTES);
    private final InvoiceAcknowledgmentCodec acknowledgmentCodec = new InvoiceAcknowledgmentCodec(
            MAX_FILENAME_BYTES,
            ParserTcpServer.MAX_ACK_MESSAGE_BYTES);

    private ParserTcpServer server;

    @AfterEach
    void closeServer() {
        if (server != null) {
            server.close();
        }
    }

    @Test
    void serverStartsOnAutomaticallyAllocatedPort() throws Exception {
        startServer(frame -> InvoiceAcknowledgment.accepted(frame.getFilename()));

        assertTrue(server.getLocalPort() > 0);
    }

    @Test
    void invoiceTransferFrameReachesHandler() throws Exception {
        AtomicReference<InvoiceTransferFrame> received = new AtomicReference<>();
        startServer(frame -> {
            received.set(frame);
            return InvoiceAcknowledgment.accepted(frame.getFilename());
        });
        InvoiceTransferFrame frame = sampleFrame("invoice.xml", bytes("<invoice/>"));

        InvoiceAcknowledgment acknowledgment = sendFrame(frame);

        assertEquals(InvoiceAckStatus.ACCEPTED, acknowledgment.getStatus());
        assertEquals(frame, received.get());
    }

    @Test
    void acceptedAcknowledgmentIsReturned() throws Exception {
        startServer(frame -> InvoiceAcknowledgment.accepted(frame.getFilename(), "Accepted"));

        InvoiceAcknowledgment acknowledgment = sendFrame(sampleFrame("accepted.xml", bytes("<invoice/>")));

        assertEquals(InvoiceAckStatus.ACCEPTED, acknowledgment.getStatus());
        assertEquals("accepted.xml", acknowledgment.getFilename());
        assertEquals("Accepted", acknowledgment.getMessage());
    }

    @Test
    void rejectedAcknowledgmentIsReturned() throws Exception {
        startServer(frame -> InvoiceAcknowledgment.rejected(frame.getFilename(), "Rejected"));

        InvoiceAcknowledgment acknowledgment = sendFrame(sampleFrame("rejected.xml", bytes("<invoice/>")));

        assertEquals(InvoiceAckStatus.REJECTED, acknowledgment.getStatus());
        assertEquals("rejected.xml", acknowledgment.getFilename());
        assertEquals("Rejected", acknowledgment.getMessage());
    }

    @Test
    void utf8FilenameSurvivesCompleteSocketRoundTrip() throws Exception {
        String filename = "račun-ž.xml";
        AtomicReference<String> receivedFilename = new AtomicReference<>();
        startServer(frame -> {
            receivedFilename.set(frame.getFilename());
            return InvoiceAcknowledgment.accepted(frame.getFilename());
        });

        InvoiceAcknowledgment acknowledgment = sendFrame(sampleFrame(filename, bytes("<invoice/>")));

        assertEquals(filename, receivedFilename.get());
        assertEquals(filename, acknowledgment.getFilename());
    }

    @Test
    void arbitraryXmlBytesSurviveTransport() throws Exception {
        byte[] xmlBytes = new byte[] {0, 1, 2, 10, 13, 31, 65, -1, -2};
        AtomicReference<byte[]> receivedXml = new AtomicReference<>();
        startServer(frame -> {
            receivedXml.set(frame.getXmlContent());
            return InvoiceAcknowledgment.accepted(frame.getFilename());
        });

        sendFrame(sampleFrame("binary.xml", xmlBytes));

        assertArrayEquals(xmlBytes, receivedXml.get());
    }

    @Test
    void handlerAcknowledgmentFilenameMustMatchIncomingFilename() throws Exception {
        startServer(frame -> InvoiceAcknowledgment.accepted("other.xml"));

        InvoiceAcknowledgment acknowledgment = sendFrame(sampleFrame("invoice.xml", bytes("<invoice/>")));

        assertEquals(InvoiceAckStatus.REJECTED, acknowledgment.getStatus());
        assertEquals("invoice.xml", acknowledgment.getFilename());
    }

    @Test
    void handlerExceptionProducesRejectedForSameFilename() throws Exception {
        startServer(frame -> {
            throw new InvoiceHandlingException("boom");
        });

        InvoiceAcknowledgment acknowledgment = sendFrame(sampleFrame("invoice.xml", bytes("<invoice/>")));

        assertEquals(InvoiceAckStatus.REJECTED, acknowledgment.getStatus());
        assertEquals("invoice.xml", acknowledgment.getFilename());
    }

    @Test
    void runtimeHandlerExceptionProducesRejectedForSameFilename() throws Exception {
        startServer(frame -> {
            throw new IllegalStateException("boom");
        });

        InvoiceAcknowledgment acknowledgment = sendFrame(sampleFrame("invoice.xml", bytes("<invoice/>")));

        assertEquals(InvoiceAckStatus.REJECTED, acknowledgment.getStatus());
        assertEquals("invoice.xml", acknowledgment.getFilename());
    }

    @Test
    void nullHandlerResponseProducesRejected() throws Exception {
        startServer(frame -> null);

        InvoiceAcknowledgment acknowledgment = sendFrame(sampleFrame("invoice.xml", bytes("<invoice/>")));

        assertEquals(InvoiceAckStatus.REJECTED, acknowledgment.getStatus());
        assertEquals("invoice.xml", acknowledgment.getFilename());
    }

    @Test
    void malformedFrameDoesNotTerminateServerAndValidClientCanConnectAfterward() throws Exception {
        startServer(frame -> InvoiceAcknowledgment.accepted(frame.getFilename()));
        sendMalformedFrame();

        InvoiceAcknowledgment acknowledgment = sendFrame(sampleFrame("valid-after-malformed.xml", bytes("<invoice/>")));

        assertEquals(InvoiceAckStatus.ACCEPTED, acknowledgment.getStatus());
        assertEquals("valid-after-malformed.xml", acknowledgment.getFilename());
    }

    @Test
    void multipleSequentialClientsAreHandled() throws Exception {
        startServer(frame -> InvoiceAcknowledgment.accepted(frame.getFilename()));

        for (int i = 0; i < 5; i++) {
            String filename = "invoice-" + i + ".xml";
            InvoiceAcknowledgment acknowledgment = sendFrame(sampleFrame(filename, bytes("<invoice/>")));
            assertEquals(InvoiceAckStatus.ACCEPTED, acknowledgment.getStatus());
            assertEquals(filename, acknowledgment.getFilename());
        }
    }

    @Test
    void multipleConcurrentClientsAreHandled() throws Exception {
        int clientCount = 12;
        CountDownLatch handled = new CountDownLatch(clientCount);
        startServer(frame -> {
            handled.countDown();
            return InvoiceAcknowledgment.accepted(frame.getFilename());
        }, 4, 4);
        ExecutorService clients = Executors.newFixedThreadPool(clientCount);
        List<Future<InvoiceAcknowledgment>> futures = new ArrayList<>();

        try {
            for (int i = 0; i < clientCount; i++) {
                final int index = i;
                futures.add(clients.submit(() -> sendFrame(sampleFrame("concurrent-" + index + ".xml", bytes("<invoice/>")))));
            }

            for (int i = 0; i < clientCount; i++) {
                InvoiceAcknowledgment acknowledgment = futures.get(i).get(5, TimeUnit.SECONDS);
                assertEquals(InvoiceAckStatus.ACCEPTED, acknowledgment.getStatus());
                assertEquals("concurrent-" + i + ".xml", acknowledgment.getFilename());
            }
            assertTrue(handled.await(1, TimeUnit.SECONDS));
        } finally {
            clients.shutdownNow();
        }
    }

    @Test
    void serverCloseReleasesListeningPort() throws Exception {
        startServer(frame -> InvoiceAcknowledgment.accepted(frame.getFilename()));
        int port = server.getLocalPort();

        server.close();

        try (ServerSocket rebound = new ServerSocket()) {
            rebound.bind(new InetSocketAddress(HOST, port));
            assertEquals(port, rebound.getLocalPort());
        }
    }

    @Test
    void repeatedCloseCallsDoNotFail() throws Exception {
        startServer(frame -> InvoiceAcknowledgment.accepted(frame.getFilename()));

        assertDoesNotThrow(() -> {
            server.close();
            server.close();
        });
    }

    @Test
    void repeatedStartCallsAreRejected() throws Exception {
        startServer(frame -> InvoiceAcknowledgment.accepted(frame.getFilename()));

        assertThrows(IllegalStateException.class, server::start);
    }

    @Test
    void constructorRejectsInvalidArguments() {
        InvoiceFrameHandler handler = frame -> InvoiceAcknowledgment.accepted(frame.getFilename());

        assertThrows(IllegalArgumentException.class, () -> new ParserTcpServer(" ", 0, 1, 1, 1, 1, 1, handler));
        assertThrows(IllegalArgumentException.class, () -> new ParserTcpServer(HOST, -1, 1, 1, 1, 1, 1, handler));
        assertThrows(IllegalArgumentException.class, () -> new ParserTcpServer(HOST, 65536, 1, 1, 1, 1, 1, handler));
        assertThrows(IllegalArgumentException.class, () -> new ParserTcpServer(HOST, 0, 0, 1, 1, 1, 1, handler));
        assertThrows(IllegalArgumentException.class, () -> new ParserTcpServer(HOST, 0, 1, 0, 1, 1, 1, handler));
        assertThrows(IllegalArgumentException.class, () -> new ParserTcpServer(HOST, 0, 1, 1, 0, 1, 1, handler));
        assertThrows(IllegalArgumentException.class, () -> new ParserTcpServer(HOST, 0, 1, 1, 1, 0, 1, handler));
        assertThrows(IllegalArgumentException.class, () -> new ParserTcpServer(HOST, 0, 1, 1, 1, 1, 0, handler));
        assertThrows(NullPointerException.class, () -> new ParserTcpServer(HOST, 0, 1, 1, 1, 1, 1, null));
    }

    private void startServer(InvoiceFrameHandler handler) throws IOException {
        startServer(handler, 2, 4);
    }

    private void startServer(InvoiceFrameHandler handler, int workerThreads, int queueCapacity) throws IOException {
        server = new ParserTcpServer(
                HOST,
                0,
                workerThreads,
                queueCapacity,
                SOCKET_TIMEOUT_MS,
                MAX_FILENAME_BYTES,
                MAX_XML_BYTES,
                handler);
        server.start();
        assertTrue(server.getLocalPort() > 0);
    }

    private InvoiceAcknowledgment sendFrame(InvoiceTransferFrame frame) throws IOException, InvoiceFrameException {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(HOST, server.getLocalPort()), SOCKET_TIMEOUT_MS);
            socket.setSoTimeout(SOCKET_TIMEOUT_MS);
            frameCodec.write(socket.getOutputStream(), frame);
            return acknowledgmentCodec.read(socket.getInputStream());
        }
    }

    private void sendMalformedFrame() throws IOException {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(HOST, server.getLocalPort()), SOCKET_TIMEOUT_MS);
            socket.setSoTimeout(SOCKET_TIMEOUT_MS);
            ByteArrayOutputStream malformed = new ByteArrayOutputStream();
            DataOutputStream output = new DataOutputStream(malformed);
            output.writeInt(10);
            output.write("abc".getBytes(StandardCharsets.UTF_8));
            socket.getOutputStream().write(malformed.toByteArray());
            socket.getOutputStream().flush();
        }
    }

    private static InvoiceTransferFrame sampleFrame(String filename, byte[] xmlBytes) {
        return new InvoiceTransferFrame(filename, xmlBytes, hashBytes());
    }

    private static byte[] bytes(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] hashBytes() {
        byte[] hash = new byte[InvoiceTransferFrame.SHA_256_LENGTH_BYTES];
        for (int i = 0; i < hash.length; i++) {
            hash[i] = (byte) i;
        }
        return hash;
    }
}
