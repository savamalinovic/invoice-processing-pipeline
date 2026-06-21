package org.unibl.etf.invoice.common.tcp;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

public class InvoiceAcknowledgmentCodec {
    public static final int ACCEPTED_STATUS_BYTE = 1;
    public static final int REJECTED_STATUS_BYTE = 0;

    private final int maxFilenameBytes;
    private final int maxMessageBytes;

    public InvoiceAcknowledgmentCodec(int maxFilenameBytes, int maxMessageBytes) {
        if (maxFilenameBytes <= 0) {
            throw new IllegalArgumentException("maxFilenameBytes must be greater than zero");
        }
        if (maxMessageBytes <= 0) {
            throw new IllegalArgumentException("maxMessageBytes must be greater than zero");
        }
        this.maxFilenameBytes = maxFilenameBytes;
        this.maxMessageBytes = maxMessageBytes;
    }

    public void write(OutputStream output, InvoiceAcknowledgment acknowledgment) throws InvoiceFrameException {
        if (output == null) {
            throw new InvoiceFrameException("Output stream must not be null");
        }
        if (acknowledgment == null) {
            throw new InvoiceFrameException("Invoice acknowledgment must not be null");
        }

        byte[] filenameBytes = acknowledgment.getFilename().getBytes(StandardCharsets.UTF_8);
        byte[] messageBytes = acknowledgment.getMessage() == null
                ? new byte[0]
                : acknowledgment.getMessage().getBytes(StandardCharsets.UTF_8);

        if (filenameBytes.length > maxFilenameBytes) {
            throw new InvoiceFrameException("Filename length exceeds configured limit: " + filenameBytes.length);
        }
        if (messageBytes.length > maxMessageBytes) {
            throw new InvoiceFrameException("Message length exceeds configured limit: " + messageBytes.length);
        }

        try {
            DataOutputStream dataOutput = new DataOutputStream(output);
            dataOutput.writeByte(statusToWireValue(acknowledgment.getStatus()));
            dataOutput.writeInt(filenameBytes.length);
            dataOutput.write(filenameBytes);
            dataOutput.writeInt(messageBytes.length);
            dataOutput.write(messageBytes);
            dataOutput.flush();
        } catch (IOException e) {
            throw new InvoiceFrameException("Could not write invoice acknowledgment", e);
        }
    }

    public InvoiceAcknowledgment read(InputStream input) throws InvoiceFrameException {
        if (input == null) {
            throw new InvoiceFrameException("Input stream must not be null");
        }

        DataInputStream dataInput = new DataInputStream(input);
        InvoiceAckStatus status = readStatus(dataInput);
        int filenameLength = readInt(dataInput, "filename length");
        validateFilenameLength(filenameLength);

        byte[] filenameBytes = new byte[filenameLength];
        readFully(dataInput, filenameBytes, "filename bytes");
        String filename = new String(filenameBytes, StandardCharsets.UTF_8);
        if (filename.isBlank()) {
            throw new InvoiceFrameException("Filename must not be blank");
        }

        int messageLength = readInt(dataInput, "message length");
        validateMessageLength(messageLength);

        byte[] messageBytes = new byte[messageLength];
        readFully(dataInput, messageBytes, "message bytes");
        String message = messageLength == 0 ? null : new String(messageBytes, StandardCharsets.UTF_8);

        try {
            return new InvoiceAcknowledgment(status, filename, message);
        } catch (IllegalArgumentException e) {
            throw new InvoiceFrameException("Invalid invoice acknowledgment", e);
        }
    }

    private static int statusToWireValue(InvoiceAckStatus status) {
        return status == InvoiceAckStatus.ACCEPTED ? ACCEPTED_STATUS_BYTE : REJECTED_STATUS_BYTE;
    }

    private static InvoiceAckStatus readStatus(DataInputStream input) throws InvoiceFrameException {
        int status;
        try {
            status = input.readUnsignedByte();
        } catch (EOFException e) {
            throw new InvoiceFrameException("Truncated acknowledgment while reading status", e);
        } catch (IOException e) {
            throw new InvoiceFrameException("Could not read acknowledgment status", e);
        }

        if (status == ACCEPTED_STATUS_BYTE) {
            return InvoiceAckStatus.ACCEPTED;
        }
        if (status == REJECTED_STATUS_BYTE) {
            return InvoiceAckStatus.REJECTED;
        }
        throw new InvoiceFrameException("Invalid acknowledgment status byte: " + status);
    }

    private static int readInt(DataInputStream input, String fieldName) throws InvoiceFrameException {
        try {
            return input.readInt();
        } catch (EOFException e) {
            throw new InvoiceFrameException("Truncated acknowledgment while reading " + fieldName, e);
        } catch (IOException e) {
            throw new InvoiceFrameException("Could not read " + fieldName, e);
        }
    }

    private static void readFully(DataInputStream input, byte[] target, String fieldName) throws InvoiceFrameException {
        try {
            input.readFully(target);
        } catch (EOFException e) {
            throw new InvoiceFrameException("Truncated acknowledgment while reading " + fieldName, e);
        } catch (IOException e) {
            throw new InvoiceFrameException("Could not read " + fieldName, e);
        }
    }

    private void validateFilenameLength(int filenameLength) throws InvoiceFrameException {
        if (filenameLength <= 0) {
            throw new InvoiceFrameException("Filename length must be greater than zero");
        }
        if (filenameLength > maxFilenameBytes) {
            throw new InvoiceFrameException("Filename length exceeds configured limit: " + filenameLength);
        }
    }

    private void validateMessageLength(int messageLength) throws InvoiceFrameException {
        if (messageLength < 0) {
            throw new InvoiceFrameException("Message length must be zero or greater");
        }
        if (messageLength > maxMessageBytes) {
            throw new InvoiceFrameException("Message length exceeds configured limit: " + messageLength);
        }
    }
}
