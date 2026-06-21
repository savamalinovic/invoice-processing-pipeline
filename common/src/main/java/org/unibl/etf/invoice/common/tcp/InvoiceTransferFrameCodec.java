package org.unibl.etf.invoice.common.tcp;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

public class InvoiceTransferFrameCodec {
    private final int maxFilenameBytes;
    private final int maxXmlBytes;

    public InvoiceTransferFrameCodec(int maxFilenameBytes, int maxXmlBytes) {
        if (maxFilenameBytes <= 0) {
            throw new IllegalArgumentException("maxFilenameBytes must be greater than zero");
        }
        if (maxXmlBytes <= 0) {
            throw new IllegalArgumentException("maxXmlBytes must be greater than zero");
        }
        this.maxFilenameBytes = maxFilenameBytes;
        this.maxXmlBytes = maxXmlBytes;
    }

    public void write(OutputStream output, InvoiceTransferFrame frame) throws InvoiceFrameException {
        if (output == null) {
            throw new InvoiceFrameException("Output stream must not be null");
        }
        if (frame == null) {
            throw new InvoiceFrameException("Invoice transfer frame must not be null");
        }

        byte[] filenameBytes = frame.getFilename().getBytes(StandardCharsets.UTF_8);
        byte[] xmlBytes = frame.getXmlContent();
        byte[] hashBytes = frame.getSha256();

        if (filenameBytes.length > maxFilenameBytes) {
            throw new InvoiceFrameException("Filename length exceeds configured limit: " + filenameBytes.length);
        }
        if (xmlBytes.length > maxXmlBytes) {
            throw new InvoiceFrameException("XML length exceeds configured limit: " + xmlBytes.length);
        }

        try {
            DataOutputStream dataOutput = new DataOutputStream(output);
            dataOutput.writeInt(filenameBytes.length);
            dataOutput.write(filenameBytes);
            dataOutput.writeInt(xmlBytes.length);
            dataOutput.write(xmlBytes);
            dataOutput.write(hashBytes);
            dataOutput.flush();
        } catch (IOException e) {
            throw new InvoiceFrameException("Could not write invoice transfer frame", e);
        }
    }

    public InvoiceTransferFrame read(InputStream input) throws InvoiceFrameException {
        if (input == null) {
            throw new InvoiceFrameException("Input stream must not be null");
        }

        DataInputStream dataInput = new DataInputStream(input);
        int filenameLength = readInt(dataInput, "filename length");
        validateFilenameLength(filenameLength);

        byte[] filenameBytes = new byte[filenameLength];
        readFully(dataInput, filenameBytes, "filename bytes");
        String filename = new String(filenameBytes, StandardCharsets.UTF_8);
        if (filename.isBlank()) {
            throw new InvoiceFrameException("Filename must not be blank");
        }

        int xmlLength = readInt(dataInput, "XML length");
        validateXmlLength(xmlLength);

        byte[] xmlBytes = new byte[xmlLength];
        readFully(dataInput, xmlBytes, "XML bytes");

        byte[] hashBytes = new byte[InvoiceTransferFrame.SHA_256_LENGTH_BYTES];
        readFully(dataInput, hashBytes, "SHA-256 hash");

        try {
            return new InvoiceTransferFrame(filename, xmlBytes, hashBytes);
        } catch (IllegalArgumentException e) {
            throw new InvoiceFrameException("Invalid invoice transfer frame", e);
        }
    }

    private static int readInt(DataInputStream input, String fieldName) throws InvoiceFrameException {
        try {
            return input.readInt();
        } catch (EOFException e) {
            throw new InvoiceFrameException("Truncated frame while reading " + fieldName, e);
        } catch (IOException e) {
            throw new InvoiceFrameException("Could not read " + fieldName, e);
        }
    }

    private static void readFully(DataInputStream input, byte[] target, String fieldName) throws InvoiceFrameException {
        try {
            input.readFully(target);
        } catch (EOFException e) {
            throw new InvoiceFrameException("Truncated frame while reading " + fieldName, e);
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

    private void validateXmlLength(int xmlLength) throws InvoiceFrameException {
        if (xmlLength < 0) {
            throw new InvoiceFrameException("XML length must be zero or greater");
        }
        if (xmlLength > maxXmlBytes) {
            throw new InvoiceFrameException("XML length exceeds configured limit: " + xmlLength);
        }
    }
}
