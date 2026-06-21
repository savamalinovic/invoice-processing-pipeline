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

class InvoiceTransferFrameCodecTest {
    private static final int MAX_FILENAME_BYTES = 64;
    private static final int MAX_XML_BYTES = 1024;

    private final InvoiceTransferFrameCodec codec = new InvoiceTransferFrameCodec(MAX_FILENAME_BYTES, MAX_XML_BYTES);

    @Test
    void encodesAndDecodesRoundTripWithAsciiFilename() throws Exception {
        InvoiceTransferFrame frame = new InvoiceTransferFrame("invoice.xml", bytes("<invoice/>"), hashBytes());

        InvoiceTransferFrame decoded = roundTrip(frame);

        assertEquals(frame, decoded);
        assertEquals(frame.hashCode(), decoded.hashCode());
        assertEquals("invoice.xml", decoded.getFilename());
    }

    @Test
    void encodesAndDecodesUtf8FilenameContainingNonAsciiCharacters() throws Exception {
        InvoiceTransferFrame frame = new InvoiceTransferFrame("račun-ž.xml", bytes("<invoice/>"), hashBytes());

        InvoiceTransferFrame decoded = roundTrip(frame);

        assertEquals("račun-ž.xml", decoded.getFilename());
        assertArrayEquals(frame.getXmlContent(), decoded.getXmlContent());
        assertArrayEquals(frame.getSha256(), decoded.getSha256());
    }

    @Test
    void preservesEmptyXmlContent() throws Exception {
        InvoiceTransferFrame frame = new InvoiceTransferFrame("empty.xml", new byte[0], hashBytes());

        InvoiceTransferFrame decoded = roundTrip(frame);

        assertArrayEquals(new byte[0], decoded.getXmlContent());
    }

    @Test
    void preservesArbitraryXmlBytesExactly() throws Exception {
        byte[] xmlBytes = new byte[] {0, 1, 2, 3, 10, 13, 31, 65, 66, -1, -2};
        InvoiceTransferFrame frame = new InvoiceTransferFrame("binary.xml", xmlBytes, hashBytes());

        InvoiceTransferFrame decoded = roundTrip(frame);

        assertArrayEquals(xmlBytes, decoded.getXmlContent());
    }

    @Test
    void preservesAllThirtyTwoHashBytesExactly() throws Exception {
        byte[] hash = hashBytes();
        InvoiceTransferFrame frame = new InvoiceTransferFrame("hash.xml", bytes("<invoice/>"), hash);

        InvoiceTransferFrame decoded = roundTrip(frame);

        assertArrayEquals(hash, decoded.getSha256());
    }

    @Test
    void writesBigEndianFilenameLength() throws Exception {
        byte[] encoded = encode(new InvoiceTransferFrame("abc.xml", bytes("<invoice/>"), hashBytes()));

        assertArrayEquals(new byte[] {0, 0, 0, 7}, Arrays.copyOfRange(encoded, 0, 4));
    }

    @Test
    void writesBigEndianXmlLength() throws Exception {
        byte[] encoded = encode(new InvoiceTransferFrame("a.xml", bytes("12345"), hashBytes()));
        int xmlLengthOffset = Integer.BYTES + "a.xml".getBytes(StandardCharsets.UTF_8).length;

        assertArrayEquals(new byte[] {0, 0, 0, 5}, Arrays.copyOfRange(encoded, xmlLengthOffset, xmlLengthOffset + 4));
    }

    @Test
    void rejectsFilenameExceedingConfiguredLimitWhileWriting() {
        InvoiceTransferFrameCodec smallCodec = new InvoiceTransferFrameCodec(3, MAX_XML_BYTES);
        InvoiceTransferFrame frame = new InvoiceTransferFrame("abcd", bytes("<invoice/>"), hashBytes());

        InvoiceFrameException exception = assertThrows(
                InvoiceFrameException.class,
                () -> smallCodec.write(new ByteArrayOutputStream(), frame));

        assertTrue(exception.getMessage().contains("Filename length exceeds configured limit"));
    }

    @Test
    void rejectsXmlExceedingConfiguredLimitWhileWriting() {
        InvoiceTransferFrameCodec smallCodec = new InvoiceTransferFrameCodec(MAX_FILENAME_BYTES, 2);
        InvoiceTransferFrame frame = new InvoiceTransferFrame("invoice.xml", bytes("123"), hashBytes());

        InvoiceFrameException exception = assertThrows(
                InvoiceFrameException.class,
                () -> smallCodec.write(new ByteArrayOutputStream(), frame));

        assertTrue(exception.getMessage().contains("XML length exceeds configured limit"));
    }

    @Test
    void rejectsNegativeFilenameLengthWhileReading() throws Exception {
        InvoiceFrameException exception = assertThrows(
                InvoiceFrameException.class,
                () -> codec.read(input(frameWithOnlyInt(-1))));

        assertTrue(exception.getMessage().contains("Filename length must be greater than zero"));
    }

    @Test
    void rejectsZeroFilenameLengthWhileReading() throws Exception {
        InvoiceFrameException exception = assertThrows(
                InvoiceFrameException.class,
                () -> codec.read(input(frameWithOnlyInt(0))));

        assertTrue(exception.getMessage().contains("Filename length must be greater than zero"));
    }

    @Test
    void rejectsFilenameLengthExceedingLimitBeforeAllocation() throws Exception {
        InvoiceFrameException exception = assertThrows(
                InvoiceFrameException.class,
                () -> codec.read(input(frameWithOnlyInt(MAX_FILENAME_BYTES + 1))));

        assertTrue(exception.getMessage().contains("Filename length exceeds configured limit"));
        assertNull(exception.getCause());
    }

    @Test
    void rejectsNegativeXmlLengthWhileReading() throws Exception {
        InvoiceFrameException exception = assertThrows(
                InvoiceFrameException.class,
                () -> codec.read(input(frameWithFilenameAndXmlLength("invoice.xml", -1))));

        assertTrue(exception.getMessage().contains("XML length must be zero or greater"));
    }

    @Test
    void rejectsXmlLengthExceedingLimitBeforeAllocation() throws Exception {
        InvoiceFrameException exception = assertThrows(
                InvoiceFrameException.class,
                () -> codec.read(input(frameWithFilenameAndXmlLength("invoice.xml", MAX_XML_BYTES + 1))));

        assertTrue(exception.getMessage().contains("XML length exceeds configured limit"));
        assertNull(exception.getCause());
    }

    @Test
    void rejectsTruncatedFilename() throws Exception {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        DataOutputStream dataOutput = new DataOutputStream(output);
        dataOutput.writeInt(4);
        dataOutput.write(bytes("ab"));

        InvoiceFrameException exception = assertThrows(
                InvoiceFrameException.class,
                () -> codec.read(input(output.toByteArray())));

        assertTrue(exception.getMessage().contains("Truncated frame while reading filename bytes"));
    }

    @Test
    void rejectsTruncatedXml() throws Exception {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        DataOutputStream dataOutput = new DataOutputStream(output);
        writeFilename(dataOutput, "invoice.xml");
        dataOutput.writeInt(5);
        dataOutput.write(bytes("12"));

        InvoiceFrameException exception = assertThrows(
                InvoiceFrameException.class,
                () -> codec.read(input(output.toByteArray())));

        assertTrue(exception.getMessage().contains("Truncated frame while reading XML bytes"));
    }

    @Test
    void rejectsTruncatedHash() throws Exception {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        DataOutputStream dataOutput = new DataOutputStream(output);
        writeFilename(dataOutput, "invoice.xml");
        dataOutput.writeInt(0);
        dataOutput.write(new byte[] {1, 2, 3});

        InvoiceFrameException exception = assertThrows(
                InvoiceFrameException.class,
                () -> codec.read(input(output.toByteArray())));

        assertTrue(exception.getMessage().contains("Truncated frame while reading SHA-256 hash"));
    }

    @Test
    void rejectsHashLengthOtherThanThirtyTwoInFrame() {
        IllegalArgumentException exception = assertThrows(
                IllegalArgumentException.class,
                () -> new InvoiceTransferFrame("invoice.xml", bytes("<invoice/>"), new byte[31]));

        assertTrue(exception.getMessage().contains("exactly 32 bytes"));
    }

    @Test
    void constructorDefensivelyCopiesSuppliedByteArrays() {
        byte[] xml = bytes("<invoice/>");
        byte[] hash = hashBytes();
        InvoiceTransferFrame frame = new InvoiceTransferFrame("invoice.xml", xml, hash);

        xml[0] = 'X';
        hash[0] = 99;

        assertArrayEquals(bytes("<invoice/>"), frame.getXmlContent());
        assertEquals(0, frame.getSha256()[0]);
    }

    @Test
    void returnedByteArraysCannotMutateInternalFrameState() {
        InvoiceTransferFrame frame = new InvoiceTransferFrame("invoice.xml", bytes("<invoice/>"), hashBytes());

        byte[] returnedXml = frame.getXmlContent();
        byte[] returnedHash = frame.getSha256();
        returnedXml[0] = 'X';
        returnedHash[0] = 99;

        assertArrayEquals(bytes("<invoice/>"), frame.getXmlContent());
        assertEquals(0, frame.getSha256()[0]);
    }

    @Test
    void codecDoesNotCloseCallerProvidedStreams() throws Exception {
        CloseTrackingOutputStream output = new CloseTrackingOutputStream();
        InvoiceTransferFrame frame = new InvoiceTransferFrame("invoice.xml", bytes("<invoice/>"), hashBytes());

        codec.write(output, frame);

        assertFalse(output.isClosed());

        CloseTrackingInputStream input = new CloseTrackingInputStream(output.toByteArray());
        codec.read(input);

        assertFalse(input.isClosed());
    }

    @Test
    void multipleFramesCanBeWrittenAndReadSequentially() throws Exception {
        InvoiceTransferFrame first = new InvoiceTransferFrame("first.xml", bytes("<first/>"), hashBytes());
        InvoiceTransferFrame second = new InvoiceTransferFrame("second.xml", bytes("<second/>"), reversedHashBytes());
        ByteArrayOutputStream output = new ByteArrayOutputStream();

        codec.write(output, first);
        codec.write(output, second);

        ByteArrayInputStream input = new ByteArrayInputStream(output.toByteArray());
        assertEquals(first, codec.read(input));
        assertEquals(second, codec.read(input));
        assertEquals(0, input.available());
    }

    @Test
    void toStringDoesNotPrintCompleteXmlContentOrHashBytes() {
        InvoiceTransferFrame frame = new InvoiceTransferFrame("invoice.xml", bytes("<invoice>secret</invoice>"), hashBytes());

        String text = frame.toString();

        assertTrue(text.contains("invoice.xml"));
        assertTrue(text.contains("xmlContentLength="));
        assertTrue(text.contains("sha256Length=32"));
        assertFalse(text.contains("secret"));
        assertFalse(text.contains(Arrays.toString(hashBytes())));
    }

    private InvoiceTransferFrame roundTrip(InvoiceTransferFrame frame) throws Exception {
        return codec.read(input(encode(frame)));
    }

    private byte[] encode(InvoiceTransferFrame frame) throws Exception {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        codec.write(output, frame);
        return output.toByteArray();
    }

    private static byte[] frameWithOnlyInt(int value) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        DataOutputStream dataOutput = new DataOutputStream(output);
        dataOutput.writeInt(value);
        return output.toByteArray();
    }

    private static byte[] frameWithFilenameAndXmlLength(String filename, int xmlLength) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        DataOutputStream dataOutput = new DataOutputStream(output);
        writeFilename(dataOutput, filename);
        dataOutput.writeInt(xmlLength);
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

    private static byte[] hashBytes() {
        byte[] hash = new byte[InvoiceTransferFrame.SHA_256_LENGTH_BYTES];
        for (int i = 0; i < hash.length; i++) {
            hash[i] = (byte) i;
        }
        return hash;
    }

    private static byte[] reversedHashBytes() {
        byte[] hash = new byte[InvoiceTransferFrame.SHA_256_LENGTH_BYTES];
        for (int i = 0; i < hash.length; i++) {
            hash[i] = (byte) (InvoiceTransferFrame.SHA_256_LENGTH_BYTES - i);
        }
        return hash;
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
