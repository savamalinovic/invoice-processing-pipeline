package org.unibl.etf.invoice.watcher.tcp;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;

import org.junit.jupiter.api.Test;
import org.unibl.etf.invoice.common.security.Sha256Utils;
import org.unibl.etf.invoice.common.tcp.InvoiceAckStatus;
import org.unibl.etf.invoice.common.tcp.InvoiceAcknowledgment;
import org.unibl.etf.invoice.common.tcp.InvoiceAcknowledgmentCodec;
import org.unibl.etf.invoice.common.tcp.InvoiceFrameException;
import org.unibl.etf.invoice.common.tcp.InvoiceTransferFrame;
import org.unibl.etf.invoice.common.tcp.InvoiceTransferFrameCodec;

class ParserTcpClientTest {
    private static final String HOST = "127.0.0.1";
    private static final int CONNECT_TIMEOUT_MS = 1000;
    private static final int READ_TIMEOUT_MS = 1000;
    private static final int SHORT_READ_TIMEOUT_MS = 200;
    private static final int MAX_FILENAME_BYTES = 128;
    private static final int MAX_XML_BYTES = 1024;
    private static final int WAIT_SECONDS = 5;

    @Test
    void acceptedAcknowledgmentIsReturned() throws Exception {
        try (FakeParserServer server = FakeParserServer.start(responding(
                frame -> InvoiceAcknowledgment.accepted(frame.getFilename(), "Accepted")))) {
            ParserTcpClient client = clientFor(server);

            InvoiceAcknowledgment acknowledgment = client.send("invoice.xml", bytes("<invoice/>"));

            assertEquals(InvoiceAckStatus.ACCEPTED, acknowledgment.getStatus());
            assertEquals("invoice.xml", acknowledgment.getFilename());
            assertEquals("Accepted", acknowledgment.getMessage());
            server.assertNoErrors();
        }
    }

    @Test
    void rejectedAcknowledgmentWithReasonIsReturnedNormally() throws Exception {
        try (FakeParserServer server = FakeParserServer.start(responding(
                frame -> InvoiceAcknowledgment.rejected(frame.getFilename(), "Invalid invoice")))) {
            ParserTcpClient client = clientFor(server);

            InvoiceAcknowledgment acknowledgment = client.send("invoice.xml", bytes("<invoice/>"));

            assertEquals(InvoiceAckStatus.REJECTED, acknowledgment.getStatus());
            assertEquals("invoice.xml", acknowledgment.getFilename());
            assertEquals("Invalid invoice", acknowledgment.getMessage());
            server.assertNoErrors();
        }
    }

    @Test
    void utf8FilenameSurvivesRoundTrip() throws Exception {
        String filename = "račun-ž.xml";
        try (FakeParserServer server = FakeParserServer.start(responding(
                frame -> InvoiceAcknowledgment.accepted(frame.getFilename())))) {
            ParserTcpClient client = clientFor(server);

            InvoiceAcknowledgment acknowledgment = client.send(filename, bytes("<invoice/>"));
            InvoiceTransferFrame receivedFrame = server.takeFrame();

            assertEquals(filename, receivedFrame.getFilename());
            assertEquals(filename, acknowledgment.getFilename());
            server.assertNoErrors();
        }
    }

    @Test
    void arbitraryXmlBytesArriveUnchanged() throws Exception {
        byte[] xml = new byte[] {0, 1, 2, 10, 13, 31, 65, -1, -2};
        try (FakeParserServer server = FakeParserServer.start(responding(
                frame -> InvoiceAcknowledgment.accepted(frame.getFilename())))) {
            ParserTcpClient client = clientFor(server);

            client.send("binary.xml", xml);
            InvoiceTransferFrame receivedFrame = server.takeFrame();

            assertArrayEquals(xml, receivedFrame.getXmlContent());
            assertNotSame(xml, receivedFrame.getXmlContent());
            server.assertNoErrors();
        }
    }

    @Test
    void transmittedSha256MatchesXmlContent() throws Exception {
        byte[] xml = bytes("<invoice><id>INV-001</id></invoice>");
        try (FakeParserServer server = FakeParserServer.start(responding(
                frame -> InvoiceAcknowledgment.accepted(frame.getFilename())))) {
            ParserTcpClient client = clientFor(server);

            client.send("hash.xml", xml);
            InvoiceTransferFrame receivedFrame = server.takeFrame();

            assertArrayEquals(Sha256Utils.calculate(xml), receivedFrame.getSha256());
            server.assertNoErrors();
        }
    }

    @Test
    void emptyXmlContentCanBeTransportedStructurally() throws Exception {
        try (FakeParserServer server = FakeParserServer.start(responding(
                frame -> InvoiceAcknowledgment.accepted(frame.getFilename())))) {
            ParserTcpClient client = clientFor(server);

            InvoiceAcknowledgment acknowledgment = client.send("empty.xml", new byte[0]);
            InvoiceTransferFrame receivedFrame = server.takeFrame();

            assertEquals(InvoiceAckStatus.ACCEPTED, acknowledgment.getStatus());
            assertEquals(0, receivedFrame.getXmlContent().length);
            server.assertNoErrors();
        }
    }

    @Test
    void callerXmlArrayIsNotModified() throws Exception {
        byte[] xml = bytes("<invoice/>");
        byte[] original = xml.clone();
        try (FakeParserServer server = FakeParserServer.start(responding(
                frame -> InvoiceAcknowledgment.accepted(frame.getFilename())))) {
            ParserTcpClient client = clientFor(server);

            client.send("unchanged.xml", xml);

            assertArrayEquals(original, xml);
            server.assertNoErrors();
        }
    }

    @Test
    void acknowledgmentFilenameMismatchThrowsParserCommunicationException() throws Exception {
        try (FakeParserServer server = FakeParserServer.start(responding(
                frame -> InvoiceAcknowledgment.accepted("other.xml")))) {
            ParserTcpClient client = clientFor(server);

            ParserCommunicationException exception = assertThrows(
                    ParserCommunicationException.class,
                    () -> client.send("invoice.xml", bytes("<invoice/>")));

            assertTrue(exception.getMessage().contains(HOST));
            assertTrue(exception.getMessage().contains(String.valueOf(server.getPort())));
            assertTrue(exception.getMessage().contains("invoice.xml"));
            server.assertNoErrors();
        }
    }

    @Test
    void malformedOrTruncatedAcknowledgmentThrowsParserCommunicationException() throws Exception {
        try (FakeParserServer server = FakeParserServer.start((socket, frameCodec, acknowledgmentCodec, frames) -> {
            InvoiceTransferFrame frame = frameCodec.read(socket.getInputStream());
            frames.add(frame);
            socket.getOutputStream().write(InvoiceAcknowledgmentCodec.ACCEPTED_STATUS_BYTE);
            socket.getOutputStream().flush();
        })) {
            ParserTcpClient client = clientFor(server);

            ParserCommunicationException exception = assertThrows(
                    ParserCommunicationException.class,
                    () -> client.send("truncated-ack.xml", bytes("<invoice/>")));

            assertTrue(exception.getMessage().contains("truncated-ack.xml"));
            assertTrue(exception.getCause() instanceof InvoiceFrameException);
            server.assertNoErrors();
        }
    }

    @Test
    void serverClosesWithoutAcknowledgmentThrowsParserCommunicationException() throws Exception {
        try (FakeParserServer server = FakeParserServer.start((socket, frameCodec, acknowledgmentCodec, frames) -> {
            InvoiceTransferFrame frame = frameCodec.read(socket.getInputStream());
            frames.add(frame);
        })) {
            ParserTcpClient client = clientFor(server);

            ParserCommunicationException exception = assertThrows(
                    ParserCommunicationException.class,
                    () -> client.send("no-ack.xml", bytes("<invoice/>")));

            assertTrue(exception.getMessage().contains("no-ack.xml"));
            assertTrue(exception.getCause() instanceof InvoiceFrameException);
            server.assertNoErrors();
        }
    }

    @Test
    void connectionRefusedThrowsParserCommunicationException() throws Exception {
        int port = availablePort();
        ParserTcpClient client = new ParserTcpClient(
                HOST,
                port,
                CONNECT_TIMEOUT_MS,
                READ_TIMEOUT_MS,
                MAX_FILENAME_BYTES,
                MAX_XML_BYTES);

        ParserCommunicationException exception = assertThrows(
                ParserCommunicationException.class,
                () -> client.send("refused.xml", bytes("<invoice/>")));

        assertTrue(exception.getMessage().contains(HOST));
        assertTrue(exception.getMessage().contains(String.valueOf(port)));
        assertTrue(exception.getMessage().contains("refused.xml"));
        assertTrue(exception.getCause() instanceof IOException);
    }

    @Test
    void socketReadTimeoutThrowsParserCommunicationException() throws Exception {
        CountDownLatch frameReceived = new CountDownLatch(1);
        CountDownLatch releaseServer = new CountDownLatch(1);
        try (FakeParserServer server = FakeParserServer.start((socket, frameCodec, acknowledgmentCodec, frames) -> {
            InvoiceTransferFrame frame = frameCodec.read(socket.getInputStream());
            frames.add(frame);
            frameReceived.countDown();
            releaseServer.await(WAIT_SECONDS, TimeUnit.SECONDS);
        })) {
            ParserTcpClient client = new ParserTcpClient(
                    HOST,
                    server.getPort(),
                    CONNECT_TIMEOUT_MS,
                    SHORT_READ_TIMEOUT_MS,
                    MAX_FILENAME_BYTES,
                    MAX_XML_BYTES);

            try {
                ParserCommunicationException exception = assertThrows(
                        ParserCommunicationException.class,
                        () -> client.send("timeout.xml", bytes("<invoice/>")));

                assertTrue(frameReceived.await(WAIT_SECONDS, TimeUnit.SECONDS));
                assertTrue(exception.getMessage().contains("timeout.xml"));
                assertTrue(exception.getCause() instanceof InvoiceFrameException);
            } finally {
                releaseServer.countDown();
            }
        }
    }

    @Test
    void filenameExceedingConfiguredLimitThrowsParserCommunicationException() throws Exception {
        try (FakeParserServer server = FakeParserServer.start(discardingInput())) {
            ParserTcpClient client = new ParserTcpClient(HOST, server.getPort(), CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS, 3, MAX_XML_BYTES);

            ParserCommunicationException exception = assertThrows(
                    ParserCommunicationException.class,
                    () -> client.send("long-name.xml", bytes("<invoice/>")));

            assertTrue(exception.getMessage().contains("long-name.xml"));
            assertTrue(exception.getCause() instanceof InvoiceFrameException);
        }
    }

    @Test
    void xmlExceedingConfiguredLimitThrowsParserCommunicationException() throws Exception {
        try (FakeParserServer server = FakeParserServer.start(discardingInput())) {
            ParserTcpClient client = new ParserTcpClient(HOST, server.getPort(), CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS, MAX_FILENAME_BYTES, 4);

            ParserCommunicationException exception = assertThrows(
                    ParserCommunicationException.class,
                    () -> client.send("too-large.xml", bytes("<invoice/>")));

            assertTrue(exception.getMessage().contains("too-large.xml"));
            assertTrue(exception.getCause() instanceof InvoiceFrameException);
        }
    }

    @Test
    void nullFilenameIsRejected() {
        ParserTcpClient client = new ParserTcpClient(HOST, 1, CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS, MAX_FILENAME_BYTES, MAX_XML_BYTES);

        assertThrows(ParserCommunicationException.class, () -> client.send(null, bytes("<invoice/>")));
    }

    @Test
    void blankFilenameIsRejected() {
        ParserTcpClient client = new ParserTcpClient(HOST, 1, CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS, MAX_FILENAME_BYTES, MAX_XML_BYTES);

        assertThrows(ParserCommunicationException.class, () -> client.send("   ", bytes("<invoice/>")));
    }

    @Test
    void nullXmlIsRejected() {
        ParserTcpClient client = new ParserTcpClient(HOST, 1, CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS, MAX_FILENAME_BYTES, MAX_XML_BYTES);

        assertThrows(ParserCommunicationException.class, () -> client.send("invoice.xml", null));
    }

    @Test
    void multipleSequentialSendsUseSeparateConnections() throws Exception {
        try (FakeParserServer server = FakeParserServer.start(responding(
                frame -> InvoiceAcknowledgment.accepted(frame.getFilename())))) {
            ParserTcpClient client = clientFor(server);

            for (int i = 0; i < 5; i++) {
                String filename = "sequential-" + i + ".xml";
                InvoiceAcknowledgment acknowledgment = client.send(filename, bytes("<invoice/>"));
                assertEquals(InvoiceAckStatus.ACCEPTED, acknowledgment.getStatus());
                assertEquals(filename, acknowledgment.getFilename());
            }

            assertEquals(5, server.getReceivedFrameCount());
            server.assertNoErrors();
        }
    }

    @Test
    void multipleConcurrentSendsCanShareOneClientInstance() throws Exception {
        int clientCount = 12;
        try (FakeParserServer server = FakeParserServer.start(responding(
                frame -> InvoiceAcknowledgment.accepted(frame.getFilename())))) {
            ParserTcpClient client = clientFor(server);
            ExecutorService clients = Executors.newFixedThreadPool(clientCount);
            List<Future<InvoiceAcknowledgment>> futures = new ArrayList<>();

            try {
                for (int i = 0; i < clientCount; i++) {
                    final int index = i;
                    futures.add(clients.submit(() -> client.send(
                            "concurrent-" + index + ".xml",
                            bytes("<invoice>" + index + "</invoice>"))));
                }

                for (int i = 0; i < clientCount; i++) {
                    InvoiceAcknowledgment acknowledgment = futures.get(i).get(WAIT_SECONDS, TimeUnit.SECONDS);
                    assertEquals(InvoiceAckStatus.ACCEPTED, acknowledgment.getStatus());
                    assertEquals("concurrent-" + i + ".xml", acknowledgment.getFilename());
                }

                assertEquals(clientCount, server.getReceivedFrameCount());
                server.assertNoErrors();
            } finally {
                clients.shutdownNow();
                assertTrue(clients.awaitTermination(WAIT_SECONDS, TimeUnit.SECONDS));
            }
        }
    }

    @Test
    void clientClosesSocketAfterReceivingAcknowledgment() throws Exception {
        CountDownLatch clientClosed = new CountDownLatch(1);
        try (FakeParserServer server = FakeParserServer.start((socket, frameCodec, acknowledgmentCodec, frames) -> {
            socket.setSoTimeout(2000);
            InvoiceTransferFrame frame = frameCodec.read(socket.getInputStream());
            frames.add(frame);
            acknowledgmentCodec.write(socket.getOutputStream(), InvoiceAcknowledgment.accepted(frame.getFilename()));
            if (socket.getInputStream().read() == -1) {
                clientClosed.countDown();
            }
        })) {
            ParserTcpClient client = clientFor(server);

            InvoiceAcknowledgment acknowledgment = client.send("close.xml", bytes("<invoice/>"));

            assertEquals(InvoiceAckStatus.ACCEPTED, acknowledgment.getStatus());
            assertTrue(clientClosed.await(WAIT_SECONDS, TimeUnit.SECONDS));
            server.assertNoErrors();
        }
    }

    private static ParserTcpClient clientFor(FakeParserServer server) {
        return new ParserTcpClient(
                HOST,
                server.getPort(),
                CONNECT_TIMEOUT_MS,
                READ_TIMEOUT_MS,
                MAX_FILENAME_BYTES,
                MAX_XML_BYTES);
    }

    private static ServerHandler responding(Function<InvoiceTransferFrame, InvoiceAcknowledgment> responseFactory) {
        return (socket, frameCodec, acknowledgmentCodec, frames) -> {
            InvoiceTransferFrame frame = frameCodec.read(socket.getInputStream());
            frames.add(frame);
            acknowledgmentCodec.write(socket.getOutputStream(), responseFactory.apply(frame));
        };
    }

    private static ServerHandler discardingInput() {
        return (socket, frameCodec, acknowledgmentCodec, frames) -> {
            socket.setSoTimeout(1000);
            try {
                while (socket.getInputStream().read() != -1) {
                    // Wait until the client closes its request-scoped socket.
                }
            } catch (SocketTimeoutException ignored) {
                // The client may fail before writing any bytes.
            }
        };
    }

    private static byte[] bytes(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }

    private static int availablePort() throws IOException {
        try (ServerSocket socket = new ServerSocket(0)) {
            socket.setReuseAddress(true);
            return socket.getLocalPort();
        }
    }

    @FunctionalInterface
    private interface ServerHandler {
        void handle(
                Socket socket,
                InvoiceTransferFrameCodec frameCodec,
                InvoiceAcknowledgmentCodec acknowledgmentCodec,
                BlockingQueue<InvoiceTransferFrame> frames) throws Exception;
    }

    private static final class FakeParserServer implements AutoCloseable {
        private final InvoiceTransferFrameCodec frameCodec = new InvoiceTransferFrameCodec(
                MAX_FILENAME_BYTES,
                MAX_XML_BYTES);
        private final InvoiceAcknowledgmentCodec acknowledgmentCodec = new InvoiceAcknowledgmentCodec(
                MAX_FILENAME_BYTES,
                ParserTcpClient.MAX_ACK_MESSAGE_BYTES);
        private final ServerSocket serverSocket;
        private final ExecutorService acceptExecutor = Executors.newSingleThreadExecutor();
        private final ExecutorService clientExecutor = Executors.newCachedThreadPool();
        private final BlockingQueue<InvoiceTransferFrame> receivedFrames = new LinkedBlockingQueue<>();
        private final BlockingQueue<Throwable> errors = new LinkedBlockingQueue<>();
        private final AtomicBoolean closed = new AtomicBoolean(false);
        private final ServerHandler handler;

        private FakeParserServer(ServerHandler handler) throws IOException {
            this.handler = handler;
            this.serverSocket = new ServerSocket(0);
            this.serverSocket.setReuseAddress(true);
            this.acceptExecutor.submit(this::acceptLoop);
        }

        private static FakeParserServer start(ServerHandler handler) throws IOException {
            return new FakeParserServer(handler);
        }

        private int getPort() {
            return serverSocket.getLocalPort();
        }

        private InvoiceTransferFrame takeFrame() throws InterruptedException {
            InvoiceTransferFrame frame = receivedFrames.poll(WAIT_SECONDS, TimeUnit.SECONDS);
            if (frame == null) {
                fail("Timed out waiting for fake Parser server to receive a frame");
            }
            return frame;
        }

        private int getReceivedFrameCount() {
            return receivedFrames.size();
        }

        private void assertNoErrors() {
            Throwable error = errors.poll();
            if (error != null) {
                fail("Fake Parser server failed", error);
            }
        }

        private void acceptLoop() {
            while (!closed.get()) {
                try {
                    Socket socket = serverSocket.accept();
                    clientExecutor.submit(() -> handle(socket));
                } catch (SocketException e) {
                    if (!closed.get()) {
                        errors.add(e);
                    }
                } catch (IOException | RuntimeException e) {
                    if (!closed.get()) {
                        errors.add(e);
                    }
                }
            }
        }

        private void handle(Socket socket) {
            try (Socket clientSocket = socket) {
                handler.handle(clientSocket, frameCodec, acknowledgmentCodec, receivedFrames);
            } catch (Throwable e) {
                if (!closed.get()) {
                    errors.add(e);
                }
            }
        }

        @Override
        public void close() throws Exception {
            closed.set(true);
            serverSocket.close();
            acceptExecutor.shutdownNow();
            clientExecutor.shutdownNow();
            acceptExecutor.awaitTermination(WAIT_SECONDS, TimeUnit.SECONDS);
            clientExecutor.awaitTermination(WAIT_SECONDS, TimeUnit.SECONDS);
        }
    }
}
