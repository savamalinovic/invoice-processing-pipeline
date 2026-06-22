package org.unibl.etf.invoice.parser.tcp;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.util.Objects;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.unibl.etf.invoice.common.tcp.InvoiceAcknowledgment;
import org.unibl.etf.invoice.common.tcp.InvoiceAcknowledgmentCodec;
import org.unibl.etf.invoice.common.tcp.InvoiceFrameException;
import org.unibl.etf.invoice.common.tcp.InvoiceTransferFrame;
import org.unibl.etf.invoice.common.tcp.InvoiceTransferFrameCodec;
import org.unibl.etf.invoice.parser.config.ParserConfig;

public class ParserTcpServer implements AutoCloseable {
    public static final int MAX_ACK_MESSAGE_BYTES = 4096;
    private static final Logger LOGGER = Logger.getLogger(ParserTcpServer.class.getName());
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
        } catch (IOException | RuntimeException e) {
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

        safeClose(serverSocket);
        joinAcceptThread();
        shutdownExecutor();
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
                workerExecutor.execute(() -> handleClient(clientSocket));
            } catch (SocketException e) {
                if (!closed.get()) {
                    LOGGER.log(Level.WARNING, "Parser TCP accept failed: {0}", e.getMessage());
                }
            } catch (IOException e) {
                LOGGER.log(Level.WARNING, "Parser TCP accept failed: {0}", e.getMessage());
            } catch (RuntimeException e) {
                LOGGER.log(Level.WARNING, "Parser TCP accept loop recovered from runtime error: {0}", e.getMessage());
            }
        }
    }

    private void handleClient(Socket socket) {
        try (Socket clientSocket = socket) {
            clientSocket.setSoTimeout(socketReadTimeoutMs);
            InvoiceTransferFrame frame = frameCodec.read(clientSocket.getInputStream());
            InvoiceAcknowledgment acknowledgment = handleFrame(frame);
            acknowledgmentCodec.write(clientSocket.getOutputStream(), acknowledgment);
        } catch (InvoiceFrameException e) {
            LOGGER.log(Level.WARNING, "Malformed or truncated invoice frame: {0}", e.getMessage());
        } catch (IOException e) {
            LOGGER.log(Level.WARNING, "Parser TCP client I/O failed: {0}", e.getMessage());
        }
    }

    private InvoiceAcknowledgment handleFrame(InvoiceTransferFrame frame) {
        try {
            InvoiceAcknowledgment acknowledgment = handler.handle(frame);
            if (acknowledgment == null) {
                return InvoiceAcknowledgment.rejected(frame.getFilename(), "Invoice handler did not return acknowledgment");
            }
            if (!frame.getFilename().equals(acknowledgment.getFilename())) {
                return InvoiceAcknowledgment.rejected(frame.getFilename(), "Invoice handler returned mismatched filename");
            }
            return acknowledgment;
        } catch (InvoiceHandlingException e) {
            LOGGER.log(Level.WARNING, "Invoice handler rejected frame {0}: {1}",
                    new Object[] {frame.getFilename(), e.getMessage()});
            return InvoiceAcknowledgment.rejected(frame.getFilename(), "Invoice processing failed");
        } catch (RuntimeException e) {
            LOGGER.log(Level.WARNING, "Invoice handler failed for frame {0}: {1}",
                    new Object[] {frame.getFilename(), e.getMessage()});
            return InvoiceAcknowledgment.rejected(frame.getFilename(), "Invoice processing failed");
        }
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
            LOGGER.log(Level.WARNING, "Could not close Parser TCP server socket: {0}", e.getMessage());
        }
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
