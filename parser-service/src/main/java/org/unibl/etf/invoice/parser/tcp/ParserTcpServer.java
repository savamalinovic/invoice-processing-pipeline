package org.unibl.etf.invoice.parser.tcp;

import java.io.EOFException;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.util.Objects;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.unibl.etf.invoice.common.tcp.InvoiceAcknowledgment;
import org.unibl.etf.invoice.common.tcp.InvoiceAcknowledgmentCodec;
import org.unibl.etf.invoice.common.tcp.InvoiceFrameException;
import org.unibl.etf.invoice.common.tcp.InvoiceTransferFrame;
import org.unibl.etf.invoice.common.tcp.InvoiceTransferFrameCodec;
import org.unibl.etf.invoice.parser.config.ParserConfig;

public class ParserTcpServer implements AutoCloseable {
    public static final int MAX_ACK_MESSAGE_BYTES = 4096;
    private static final Logger LOGGER = LoggerFactory.getLogger(ParserTcpServer.class);
    private static final long SHUTDOWN_TIMEOUT_SECONDS = 5;

    private final String bindHost;
    private final int port;
    private final int workerThreads;
    private final int queueCapacity;
    private final int socketReadTimeoutMs;
    private final InvoiceTransferFrameCodec frameCodec;
    private final InvoiceAcknowledgmentCodec acknowledgmentCodec;
    private final InvoiceFrameHandler handler;
    private final AtomicBoolean started = new AtomicBoolean(false);
    private final AtomicBoolean closed = new AtomicBoolean(false);

    private volatile ServerSocket serverSocket;
    private volatile ThreadPoolExecutor workerExecutor;
    private volatile Thread acceptThread;

    public ParserTcpServer(ParserConfig config, InvoiceFrameHandler handler) {
        this(
                config.getParserTcpBindHost(),
                config.getParserTcpPort(),
                config.getParserTcpWorkerThreads(),
                config.getParserTcpQueueCapacity(),
                config.getParserTcpSocketReadTimeoutMs(),
                config.getParserTcpMaxFilenameBytes(),
                config.getParserTcpMaxXmlBytes(),
                handler);
    }

    public ParserTcpServer(
            String bindHost,
            int port,
            int workerThreads,
            int queueCapacity,
            int socketReadTimeoutMs,
            int maxFilenameBytes,
            int maxXmlBytes,
            InvoiceFrameHandler handler) {
        if (bindHost == null || bindHost.isBlank()) {
            throw new IllegalArgumentException("bindHost must not be null or blank");
        }
        if (port < 0 || port > 65535) {
            throw new IllegalArgumentException("port must be between 0 and 65535");
        }
        if (workerThreads <= 0) {
            throw new IllegalArgumentException("workerThreads must be greater than zero");
        }
        if (queueCapacity <= 0) {
            throw new IllegalArgumentException("queueCapacity must be greater than zero");
        }
        if (socketReadTimeoutMs <= 0) {
            throw new IllegalArgumentException("socketReadTimeoutMs must be greater than zero");
        }
        if (maxFilenameBytes <= 0) {
            throw new IllegalArgumentException("maxFilenameBytes must be greater than zero");
        }
        if (maxXmlBytes <= 0) {
            throw new IllegalArgumentException("maxXmlBytes must be greater than zero");
        }

        this.bindHost = bindHost.trim();
        this.port = port;
        this.workerThreads = workerThreads;
        this.queueCapacity = queueCapacity;
        this.socketReadTimeoutMs = socketReadTimeoutMs;
        this.frameCodec = new InvoiceTransferFrameCodec(maxFilenameBytes, maxXmlBytes);
        this.acknowledgmentCodec = new InvoiceAcknowledgmentCodec(maxFilenameBytes, MAX_ACK_MESSAGE_BYTES);
        this.handler = Objects.requireNonNull(handler, "handler must not be null");
    }

    public void start() throws IOException {
        if (closed.get()) {
            throw new IllegalStateException("Parser TCP server has been closed");
        }
        if (!started.compareAndSet(false, true)) {
            throw new IllegalStateException("Parser TCP server has already been started");
        }

        LOGGER.info(
                "Parser TCP server startup beginning bindHost={} configuredPort={} workerThreads={} queueCapacity={}",
                bindHost,
                port,
                workerThreads,
                queueCapacity);
        ServerSocket socket = new ServerSocket();
        CountDownLatch acceptLoopStarted = new CountDownLatch(1);

        try {
            socket.bind(new InetSocketAddress(bindHost, port));
            serverSocket = socket;
            workerExecutor = createWorkerExecutor();
            acceptThread = new Thread(() -> acceptLoop(acceptLoopStarted), "parser-tcp-acceptor");
            acceptThread.setDaemon(false);
            acceptThread.start();
            awaitAcceptLoopStart(acceptLoopStarted);
            LOGGER.info(
                    "Parser TCP server listening bindHost={} localPort={} workerThreads={} queueCapacity={}",
                    bindHost,
                    socket.getLocalPort(),
                    workerThreads,
                    queueCapacity);
        } catch (IOException | RuntimeException e) {
            LOGGER.error(
                    "Parser TCP server startup failure bindHost={} configuredPort={}",
                    bindHost,
                    port,
                    e);
            started.set(false);
            safeClose(socket);
            shutdownExecutorNow();
            throw e;
        }
    }

    public int getLocalPort() {
        ServerSocket socket = serverSocket;
        if (socket == null) {
            return -1;
        }
        return socket.getLocalPort();
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }

        LOGGER.info("Parser TCP server shutdown beginning bindHost={} localPort={}", bindHost, getLocalPort());
        safeClose(serverSocket);
        joinAcceptThread();
        shutdownExecutor();
        LOGGER.info("Parser TCP server shutdown completed bindHost={} localPort={}", bindHost, getLocalPort());
    }

    private ThreadPoolExecutor createWorkerExecutor() {
        return new ThreadPoolExecutor(
                workerThreads,
                workerThreads,
                0L,
                TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(queueCapacity),
                new ParserTcpThreadFactory(),
                new ThreadPoolExecutor.CallerRunsPolicy());
    }

    private void acceptLoop(CountDownLatch acceptLoopStarted) {
        acceptLoopStarted.countDown();

        while (!closed.get()) {
            try {
                Socket clientSocket = serverSocket.accept();
                LOGGER.debug("Parser TCP connection accepted remoteAddress={}", remoteAddress(clientSocket));
                submitClient(clientSocket);
            } catch (SocketException e) {
                if (!closed.get()) {
                    LOGGER.error("Unexpected Parser TCP accept-loop failure", e);
                }
            } catch (IOException e) {
                if (!closed.get()) {
                    LOGGER.error("Unexpected Parser TCP accept-loop failure", e);
                }
            } catch (RuntimeException e) {
                if (!closed.get()) {
                    LOGGER.error("Unexpected Parser TCP accept-loop failure", e);
                }
            }
        }
    }

    private void submitClient(Socket clientSocket) {
        try {
            workerExecutor.execute(() -> handleClient(clientSocket));
        } catch (RuntimeException e) {
            safeClose(clientSocket);
            if (!closed.get()) {
                LOGGER.error("Unexpected Parser TCP client dispatch failure remoteAddress={}",
                        remoteAddress(clientSocket),
                        e);
            }
        }
    }

    private void handleClient(Socket socket) {
        String remoteAddress = remoteAddress(socket);

        try (Socket clientSocket = socket) {
            clientSocket.setSoTimeout(socketReadTimeoutMs);
            InvoiceTransferFrame frame = frameCodec.read(clientSocket.getInputStream());
            LOGGER.debug(
                    "Parser TCP frame received remoteAddress={} filename={} xmlBytes={}",
                    remoteAddress,
                    frame.getFilename(),
                    frame.getXmlContent().length);
            InvoiceAcknowledgment acknowledgment = handleFrame(frame);
            acknowledgmentCodec.write(clientSocket.getOutputStream(), acknowledgment);
            LOGGER.debug(
                    "Parser TCP acknowledgment sent remoteAddress={} filename={} status={}",
                    remoteAddress,
                    acknowledgment.getFilename(),
                    acknowledgment.getStatus());
        } catch (InvoiceFrameException e) {
            logFrameReadFailure(remoteAddress, e);
        } catch (IOException e) {
            LOGGER.warn("Parser TCP client I/O failed remoteAddress={} message={}", remoteAddress, e.getMessage());
        } catch (RuntimeException e) {
            LOGGER.error("Unexpected Parser TCP client processing error remoteAddress={}", remoteAddress, e);
        }
    }

    private InvoiceAcknowledgment handleFrame(InvoiceTransferFrame frame) {
        try {
            InvoiceAcknowledgment acknowledgment = handler.handle(frame);
            if (acknowledgment == null) {
                LOGGER.warn("Invoice handler returned null acknowledgment filename={}", frame.getFilename());
                return InvoiceAcknowledgment.rejected(frame.getFilename(), "Invoice handler did not return acknowledgment");
            }
            if (!frame.getFilename().equals(acknowledgment.getFilename())) {
                LOGGER.warn(
                        "Invoice handler returned mismatched acknowledgment filename={} acknowledgmentFilename={}",
                        frame.getFilename(),
                        acknowledgment.getFilename());
                return InvoiceAcknowledgment.rejected(frame.getFilename(), "Invoice handler returned mismatched filename");
            }
            return acknowledgment;
        } catch (InvoiceHandlingException e) {
            LOGGER.warn("Invoice handler rejected frame filename={} message={}", frame.getFilename(), e.getMessage());
            return InvoiceAcknowledgment.rejected(frame.getFilename(), "Invoice processing failed");
        } catch (RuntimeException e) {
            LOGGER.error("Unexpected invoice handler failure filename={}", frame.getFilename(), e);
            return InvoiceAcknowledgment.rejected(frame.getFilename(), "Invoice processing failed");
        }
    }

    private static void logFrameReadFailure(String remoteAddress, InvoiceFrameException e) {
        if (hasCause(e, SocketTimeoutException.class)) {
            LOGGER.warn("Parser TCP socket read timeout remoteAddress={} message={}", remoteAddress, e.getMessage());
        } else if (hasCause(e, EOFException.class)) {
            LOGGER.warn(
                    "Parser TCP client disconnected before completing frame remoteAddress={} message={}",
                    remoteAddress,
                    e.getMessage());
        } else {
            LOGGER.warn("Malformed or truncated invoice frame remoteAddress={} message={}", remoteAddress, e.getMessage());
        }
    }

    private static boolean hasCause(Throwable throwable, Class<? extends Throwable> causeType) {
        Throwable current = throwable;
        while (current != null) {
            if (causeType.isInstance(current)) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    private static void awaitAcceptLoopStart(CountDownLatch acceptLoopStarted) throws IOException {
        try {
            acceptLoopStarted.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted while starting Parser TCP server", e);
        }
    }

    private void joinAcceptThread() {
        Thread thread = acceptThread;
        if (thread == null || thread == Thread.currentThread()) {
            return;
        }

        try {
            thread.join(TimeUnit.SECONDS.toMillis(SHUTDOWN_TIMEOUT_SECONDS));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private void shutdownExecutor() {
        ThreadPoolExecutor executor = workerExecutor;
        if (executor == null) {
            return;
        }

        boolean interrupted = false;
        executor.shutdown();
        try {
            if (!executor.awaitTermination(SHUTDOWN_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                executor.shutdownNow();
                executor.awaitTermination(SHUTDOWN_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            }
        } catch (InterruptedException e) {
            interrupted = true;
            executor.shutdownNow();
        } finally {
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private void shutdownExecutorNow() {
        ThreadPoolExecutor executor = workerExecutor;
        if (executor != null) {
            executor.shutdownNow();
        }
    }

    private static void safeClose(ServerSocket socket) {
        if (socket == null) {
            return;
        }
        try {
            socket.close();
        } catch (IOException e) {
            LOGGER.warn("Could not close Parser TCP server socket message={}", e.getMessage());
        }
    }

    private static void safeClose(Socket socket) {
        if (socket == null) {
            return;
        }
        try {
            socket.close();
        } catch (IOException e) {
            LOGGER.warn("Could not close Parser TCP client socket remoteAddress={} message={}",
                    remoteAddress(socket),
                    e.getMessage());
        }
    }

    private static String remoteAddress(Socket socket) {
        if (socket == null || socket.getRemoteSocketAddress() == null) {
            return "<unknown>";
        }
        return socket.getRemoteSocketAddress().toString();
    }

    private static final class ParserTcpThreadFactory implements ThreadFactory {
        private final AtomicInteger sequence = new AtomicInteger(1);

        @Override
        public Thread newThread(Runnable runnable) {
            Thread thread = new Thread(runnable, "parser-tcp-worker-" + sequence.getAndIncrement());
            thread.setDaemon(false);
            return thread;
        }
    }
}
