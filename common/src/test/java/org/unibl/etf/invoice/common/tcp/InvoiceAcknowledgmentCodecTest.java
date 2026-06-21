package org.unibl.etf.invoice.common.tcp;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

import org.junit.jupiter.api.Test;

class InvoiceAcknowledgmentCodecTest {
    private static final int MAX_FILENAME_BYTES = 64;
    private static final int MAX_MESSAGE_BYTES = 128;

    private final InvoiceAcknowledgmentCodec codec = new InvoiceAcknowledgmentCodec(
            MAX_FILENAME_BYTES,
            MAX_MESSAGE_BYTES);

    @Test
    void acceptedRoundTrip() throws Exception {
        InvoiceAcknowledgment acknowledgment = InvoiceAcknowledgment.accepted("invoice.xml");

        InvoiceAcknowledgment decoded = roundTrip(acknowledgment);

        assertEquals(acknowledgment, decoded);
        assertEquals(acknowledgment.hashCode(), decoded.hashCode());
        assertEquals(InvoiceAckStatus.ACCEPTED, decoded.getStatus());
    }

    @Test
    void rejectedRoundTripWithReason() throws Exception {
        InvoiceAcknowledgment acknowledgment = InvoiceAcknowledgment.rejected("invoice.xml", "Invalid hash");

        InvoiceAcknowledgment decoded = roundTrip(acknowledgment);

        assertEquals(acknowledgment, decoded);
        assertEquals(InvoiceAckStatus.REJECTED, decoded.getStatus());
        assertEquals("Invalid hash", decoded.getMessage());
    }

    @Test
    void nullMessageRoundTrip() throws Exception {
        InvoiceAcknowledgment acknowledgment = InvoiceAcknowledgment.accepted("invoice.xml", null);

        InvoiceAcknowledgment decoded = roundTrip(acknowledgment);

        assertNull(decoded.getMessage());
    }

    @Test
    void utf8FilenameAndMessageRoundTrip() throws Exception {
        InvoiceAcknowledgment acknowledgment = InvoiceAcknowledgment.rejected("račun-ž.xml", "Greška u računu");

        InvoiceAcknowledgment decoded = roundTrip(acknowledgment);

        assertEquals("račun-ž.xml", decoded.getFilename());
        assertEquals("Greška u računu", decoded.getMessage());
    }

    @Test
    void writesExactStatusByteEncoding() throws Exception {
        assertEquals(1, encode(InvoiceAcknowledgment.accepted("invoice.xml"))[0]);
        assertEquals(0, encode(InvoiceAcknowledgment.rejected("invoice.xml", "Rejected"))[0]);
    }

    @Test
    void writesBigEndianFilenameAndMessageLengths() throws Exception {
        byte[] encoded = encode(InvoiceAcknowledgment.rejected("abc.xml", "hello"));

        assertArrayEquals(new byte[] {0, 0, 0, 7}, Arrays.copyOfRange(encoded, 1, 5));

        int messageLengthOffset = 1 + Integer.BYTES + "abc.xml".getBytes(StandardCharsets.UTF_8).length;
        assertArrayEquals(
                new byte[] {0, 0, 0, 5},
                Arrays.copyOfRange(encoded, messageLengthOffset, messageLengthOffset + Integer.BYTES));
    }

    @Test
    void invalidStatusByteIsRejected() throws Exception {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        output.write(2);

        InvoiceFrameException exception = assertThrows(
                InvoiceFrameException.class,
                () -> codec.read(input(output.toByteArray())));

        assertTrue(exception.getMessage().contains("Invalid acknowledgment status byte"));
    }

    @Test
    void zeroFilenameLengthIsRejected() throws Exception {
        InvoiceFrameException exception = assertThrows(
                InvoiceFrameException.class,
                () -> codec.read(input(frameWithStatusAndFilenameLength(1, 0))));

        assertTrue(exception.getMessage().contains("Filename length must be greater than zero"));
    }

    @Test
    void negativeFilenameLengthIsRejected() throws Exception {
        InvoiceFrameException exception = assertThrows(
                InvoiceFrameException.class,
                () -> codec.read(input(frameWithStatusAndFilenameLength(1, -1))));

        assertTrue(exception.getMessage().contains("Filename length must be greater than zero"));
    }

    @Test
    void filenameExceedingLimitIsRejected() throws Exception {
        InvoiceFrameException readException = assertThrows(
                InvoiceFrameException.class,
                () -> codec.read(input(frameWithStatusAndFilenameLength(1, MAX_FILENAME_BYTES + 1))));
        assertTrue(readException.getMessage().contains("Filename length exceeds configured limit"));
        assertNull(readException.getCause());

        InvoiceAcknowledgmentCodec smallCodec = new InvoiceAcknowledgmentCodec(3, MAX_MESSAGE_BYTES);
        InvoiceFrameException writeException = assertThrows(
                InvoiceFrameException.class,
                () -> smallCodec.write(new ByteArrayOutputStream(), InvoiceAcknowledgment.accepted("abcd")));
        assertTrue(writeException.getMessage().contains("Filename length exceeds configured limit"));
    }

    @Test
    void negativeMessageLengthIsRejected() throws Exception {
        InvoiceFrameException exception = assertThrows(
                InvoiceFrameException.class,
                () -> codec.read(input(frameWithFilenameAndMessageLength("invoice.xml", -1))));

        assertTrue(exception.getMessage().contains("Message length must be zero or greater"));
    }

    @Test
    void messageExceedingLimitIsRejected() throws Exception {
        InvoiceFrameException readException = assertThrows(
                InvoiceFrameException.class,
                () -> codec.read(input(frameWithFilenameAndMessageLength("invoice.xml", MAX_MESSAGE_BYTES + 1))));
        assertTrue(readException.getMessage().contains("Message length exceeds configured limit"));
        assertNull(readException.getCause());

        InvoiceAcknowledgmentCodec smallCodec = new InvoiceAcknowledgmentCodec(MAX_FILENAME_BYTES, 3);
        InvoiceFrameException writeException = assertThrows(
                InvoiceFrameException.class,
                () -> smallCodec.write(
                        new ByteArrayOutputStream(),
                        InvoiceAcknowledgment.rejected("invoice.xml", "abcd")));
        assertTrue(writeException.getMessage().contains("Message length exceeds configured limit"));
    }

    @Test
    void truncatedFilenameIsRejected() throws Exception {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        DataOutputStream dataOutput = new DataOutputStream(output);
        dataOutput.writeByte(1);
        dataOutput.writeInt(4);
        dataOutput.write(bytes("ab"));

        InvoiceFrameException exception = assertThrows(
                InvoiceFrameException.class,
                () -> codec.read(input(output.toByteArray())));

        assertTrue(exception.getMessage().contains("Truncated acknowledgment while reading filename bytes"));
    }

    @Test
    void truncatedMessageIsRejected() throws Exception {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        DataOutputStream dataOutput = new DataOutputStream(output);
        dataOutput.writeByte(0);
        writeFilename(dataOutput, "invoice.xml");
        dataOutput.writeInt(5);
        dataOutput.write(bytes("bad"));

        InvoiceFrameException exception = assertThrows(
                InvoiceFrameException.class,
                () -> codec.read(input(output.toByteArray())));

        assertTrue(exception.getMessage().contains("Truncated acknowledgment while reading message bytes"));
    }

    @Test
    void sequentialAcknowledgmentsOnOneStream() throws Exception {
        InvoiceAcknowledgment first = InvoiceAcknowledgment.accepted("first.xml");
        InvoiceAcknowledgment second = InvoiceAcknowledgment.rejected("second.xml", "Invalid hash");
        ByteArrayOutputStream output = new ByteArrayOutputStream();

        codec.write(output, first);
        codec.write(output, second);

        ByteArrayInputStream input = new ByteArrayInputStream(output.toByteArray());
        assertEquals(first, codec.read(input));
        assertEquals(second, codec.read(input));
        assertEquals(0, input.available());
    }

    @Test
    void suppliedStreamsAreNotClosed() throws Exception {
        CloseTrackingOutputStream output = new CloseTrackingOutputStream();
        codec.write(output, InvoiceAcknowledgment.accepted("invoice.xml"));

        assertFalse(output.isClosed());

        CloseTrackingInputStream input = new CloseTrackingInputStream(output.toByteArray());
        codec.read(input);

        assertFalse(input.isClosed());
    }

    @Test
    void acknowledgmentNormalizesFilenameAndBlankMessage() {
        InvoiceAcknowledgment acknowledgment = InvoiceAcknowledgment.rejected("  invoice.xml  ", "   ");

        assertEquals("invoice.xml", acknowledgment.getFilename());
        assertNull(acknowledgment.getMessage());
    }

    @Test
    void acknowledgmentRejectsInvalidConstructorArguments() {
        assertThrows(IllegalArgumentException.class, () -> new InvoiceAcknowledgment(null, "invoice.xml"));
        assertThrows(IllegalArgumentException.class, () -> InvoiceAcknowledgment.accepted(null));
        assertThrows(IllegalArgumentException.class, () -> InvoiceAcknowledgment.accepted("   "));
    }

    @Test
    void acknowledgmentToStringDoesNotPrintMessageBody() {
        InvoiceAcknowledgment acknowledgment = InvoiceAcknowledgment.rejected("invoice.xml", "Sensitive reason");

        String text = acknowledgment.toString();

        assertTrue(text.contains("REJECTED"));
        assertTrue(text.contains("invoice.xml"));
        assertTrue(text.contains("messageLength="));
        assertFalse(text.contains("Sensitive reason"));
    }

    private InvoiceAcknowledgment roundTrip(InvoiceAcknowledgment acknowledgment) throws Exception {
        return codec.read(input(encode(acknowledgment)));
    }

    private byte[] encode(InvoiceAcknowledgment acknowledgment) throws Exception {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        codec.write(output, acknowledgment);
        return output.toByteArray();
    }

    private static byte[] frameWithStatusAndFilenameLength(int status, int filenameLength) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        DataOutputStream dataOutput = new DataOutputStream(output);
        dataOutput.writeByte(status);
        dataOutput.writeInt(filenameLength);
        return output.toByteArray();
    }

    private static byte[] frameWithFilenameAndMessageLength(String filename, int messageLength) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        DataOutputStream dataOutput = new DataOutputStream(output);
        dataOutput.writeByte(1);
        writeFilename(dataOutput, filename);
        dataOutput.writeInt(messageLength);
        return output.toByteArray();
    }

    private static void writeFilename(DataOutputStream dataOutput, String filename) throws IOException {
        byte[] filenameBytes = filename.getBytes(StandardCharsets.UTF_8);
        dataOutput.writeInt(filenameBytes.length);
        dataOutput.write(filenameBytes);
    }

    private static ByteArrayInputStream input(byte[] bytes) {
        return new ByteArrayInputStream(bytes);
    }

    private static byte[] bytes(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }

    private static final class CloseTrackingOutputStream extends ByteArrayOutputStream {
        private boolean closed;

        @Override
        public void close() throws IOException {
            closed = true;
            super.close();
        }

        private boolean isClosed() {
            return closed;
        }
    }

    private static final class CloseTrackingInputStream extends ByteArrayInputStream {
        private boolean closed;

        private CloseTrackingInputStream(byte[] buffer) {
            super(buffer);
        }

        @Override
        public void close() throws IOException {
            closed = true;
            super.close();
        }

        private boolean isClosed() {
            return closed;
        }
    }
}
