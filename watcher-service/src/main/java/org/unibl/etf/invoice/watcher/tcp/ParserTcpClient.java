package org.unibl.etf.invoice.watcher.tcp;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.Objects;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.unibl.etf.invoice.common.security.Sha256Utils;
import org.unibl.etf.invoice.common.tcp.InvoiceAckStatus;
import org.unibl.etf.invoice.common.tcp.InvoiceAcknowledgment;
import org.unibl.etf.invoice.common.tcp.InvoiceAcknowledgmentCodec;
import org.unibl.etf.invoice.common.tcp.InvoiceFrameException;
import org.unibl.etf.invoice.common.tcp.InvoiceTransferFrame;
import org.unibl.etf.invoice.common.tcp.InvoiceTransferFrameCodec;
import org.unibl.etf.invoice.watcher.config.WatcherConfig;
import org.unibl.etf.invoice.watcher.processing.InvoiceSender;

public class ParserTcpClient implements InvoiceSender {
    public static final int MAX_ACK_MESSAGE_BYTES = 4096;

    private static final Logger LOGGER = LoggerFactory.getLogger(ParserTcpClient.class);
    private static final int MAX_SAFE_ACK_MESSAGE_LENGTH = 256;
    private static final String NULL_FILENAME = "<null>";

    private final String parserHost;
    private final int parserPort;
    private final int connectTimeoutMs;
    private final int readTimeoutMs;
    private final InvoiceTransferFrameCodec frameCodec;
    private final InvoiceAcknowledgmentCodec acknowledgmentCodec;

    public ParserTcpClient(WatcherConfig config) {
        this(
                config.getParserTcpHost(),
                config.getParserTcpPort(),
                config.getParserTcpConnectTimeoutMs(),
                config.getParserTcpReadTimeoutMs(),
                config.getParserTcpMaxFilenameBytes(),
                config.getParserTcpMaxXmlBytes());
    }

    public ParserTcpClient(
            String parserHost,
            int parserPort,
            int connectTimeoutMs,
            int readTimeoutMs,
            int maxFilenameBytes,
            int maxXmlBytes) {
        if (parserHost == null || parserHost.isBlank()) {
            throw new IllegalArgumentException("parserHost must not be null or blank");
        }
        if (parserPort < 1 || parserPort > 65535) {
            throw new IllegalArgumentException("parserPort must be between 1 and 65535");
        }
        if (connectTimeoutMs <= 0) {
            throw new IllegalArgumentException("connectTimeoutMs must be greater than zero");
        }
        if (readTimeoutMs <= 0) {
            throw new IllegalArgumentException("readTimeoutMs must be greater than zero");
        }
        if (maxFilenameBytes <= 0) {
            throw new IllegalArgumentException("maxFilenameBytes must be greater than zero");
        }
        if (maxXmlBytes <= 0) {
            throw new IllegalArgumentException("maxXmlBytes must be greater than zero");
        }

        this.parserHost = parserHost.trim();
        this.parserPort = parserPort;
        this.connectTimeoutMs = connectTimeoutMs;
        this.readTimeoutMs = readTimeoutMs;
        this.frameCodec = new InvoiceTransferFrameCodec(maxFilenameBytes, maxXmlBytes);
        this.acknowledgmentCodec = new InvoiceAcknowledgmentCodec(maxFilenameBytes, MAX_ACK_MESSAGE_BYTES);
    }

    @Override
    public InvoiceAcknowledgment send(String filename, byte[] xmlContent) throws ParserCommunicationException {
        String safeFilename = safeFilename(filename);

        try {
            return sendInternal(filename, xmlContent);
        } catch (ParserCommunicationException e) {
            if (!e.isLogged()) {
                LOGGER.error(
                        "Parser TCP communication failed host={} port={} filename={}",
                        parserHost,
                        parserPort,
                        safeFilename,
                        e);
            }
            throw e;
        }
    }

    private InvoiceAcknowledgment sendInternal(String filename, byte[] xmlContent) throws ParserCommunicationException {
        validateRequest(filename, xmlContent);

        byte[] sha256;
        InvoiceTransferFrame frame;
        try {
            sha256 = Sha256Utils.calculate(xmlContent);
            frame = new InvoiceTransferFrame(filename, xmlContent, sha256);
        } catch (IllegalArgumentException e) {
            throw communicationFailure(filename, "Could not create invoice transfer frame", e);
        }

        LOGGER.debug(
                "Parser TCP connection attempt beginning host={} port={} filename={}",
                parserHost,
                parserPort,
                filename);

        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(parserHost, parserPort), connectTimeoutMs);
            LOGGER.debug("Parser TCP connection established host={} port={} filename={}", parserHost, parserPort, filename);

            socket.setSoTimeout(readTimeoutMs);
            frameCodec.write(socket.getOutputStream(), frame);
            LOGGER.debug("Parser TCP frame sent filename={} xmlBytes={}", filename, xmlContent.length);

            InvoiceAcknowledgment acknowledgment = acknowledgmentCodec.read(socket.getInputStream());
            LOGGER.debug(
                    "Parser TCP acknowledgment received filename={} status={}",
                    acknowledgment.getFilename(),
                    acknowledgment.getStatus());
            verifyAcknowledgmentFilename(filename, acknowledgment);
            logAcknowledgment(acknowledgment);
            return acknowledgment;
        } catch (InvoiceFrameException e) {
            throw communicationFailure(filename, "Parser TCP frame or acknowledgment codec failed", e);
        } catch (IOException e) {
            throw communicationFailure(filename, "Parser TCP I/O failure", e);
        }
    }

    private void verifyAcknowledgmentFilename(String filename, InvoiceAcknowledgment acknowledgment)
            throws ParserCommunicationException {
        if (!Objects.equals(filename, acknowledgment.getFilename())) {
            ParserCommunicationException exception = communicationFailure(
                    filename,
                    "Parser TCP acknowledgment filename mismatch: expected " + filename
                            + " but received " + acknowledgment.getFilename());
            LOGGER.warn(
                    "Parser TCP acknowledgment filename mismatch host={} port={} filename={} acknowledgmentFilename={}",
                    parserHost,
                    parserPort,
                    filename,
                    acknowledgment.getFilename(),
                    exception);
            exception.markLogged();
            throw exception;
        }
    }

    private static void logAcknowledgment(InvoiceAcknowledgment acknowledgment) {
        if (acknowledgment.getStatus() == InvoiceAckStatus.ACCEPTED) {
            LOGGER.info("Parser TCP ACCEPTED acknowledgment received filename={}", acknowledgment.getFilename());
            return;
        }

        LOGGER.warn(
                "Parser TCP REJECTED acknowledgment received filename={} message={}",
                acknowledgment.getFilename(),
                safeAcknowledgmentMessage(acknowledgment.getMessage()));
    }

    private void validateRequest(String filename, byte[] xmlContent) throws ParserCommunicationException {
        if (filename == null || filename.isBlank()) {
            throw communicationFailure(filename, "filename must not be null or blank");
        }
        if (xmlContent == null) {
            throw communicationFailure(filename, "xmlContent must not be null");
        }
    }

    private ParserCommunicationException communicationFailure(String filename, String detail) {
        return new ParserCommunicationException(message(filename, detail));
    }

    private ParserCommunicationException communicationFailure(String filename, String detail, Throwable cause) {
        return new ParserCommunicationException(message(filename, detail), cause);
    }

    private String message(String filename, String detail) {
        return "Parser TCP communication failed host=" + parserHost
                + " port=" + parserPort
                + " filename=" + safeFilename(filename)
                + ": " + detail;
    }

    private static String safeFilename(String filename) {
        if (filename == null) {
            return NULL_FILENAME;
        }
        if (filename.isBlank()) {
            return "<blank>";
        }
        return filename;
    }

    private static String safeAcknowledgmentMessage(String message) {
        if (message == null) {
            return "<none>";
        }

        String normalized = message.replace('\r', ' ').replace('\n', ' ').replace('\t', ' ').trim();
        if (normalized.length() <= MAX_SAFE_ACK_MESSAGE_LENGTH) {
            return normalized;
        }
        return normalized.substring(0, MAX_SAFE_ACK_MESSAGE_LENGTH) + "...";
    }

}
