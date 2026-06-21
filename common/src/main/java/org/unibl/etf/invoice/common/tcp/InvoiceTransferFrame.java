package org.unibl.etf.invoice.common.tcp;

import java.io.Serializable;
import java.util.Arrays;
import java.util.Objects;

public class InvoiceTransferFrame implements Serializable {
    public static final int SHA_256_LENGTH_BYTES = 32;
    private static final long serialVersionUID = 1L;

    private final String filename;
    private final byte[] xmlContent;
    private final byte[] sha256;

    public InvoiceTransferFrame(String filename, byte[] xmlContent, byte[] sha256) {
        if (filename == null || filename.isBlank()) {
            throw new IllegalArgumentException("filename must not be null or blank");
        }
        if (xmlContent == null) {
            throw new IllegalArgumentException("xmlContent must not be null");
        }
        if (sha256 == null) {
            throw new IllegalArgumentException("sha256 must not be null");
        }
        if (sha256.length != SHA_256_LENGTH_BYTES) {
            throw new IllegalArgumentException("sha256 must contain exactly " + SHA_256_LENGTH_BYTES + " bytes");
        }

        this.filename = filename;
        this.xmlContent = Arrays.copyOf(xmlContent, xmlContent.length);
        this.sha256 = Arrays.copyOf(sha256, sha256.length);
    }

    public String getFilename() {
        return filename;
    }

    public byte[] getXmlContent() {
        return Arrays.copyOf(xmlContent, xmlContent.length);
    }

    public byte[] getSha256() {
        return Arrays.copyOf(sha256, sha256.length);
    }

    public int getXmlContentLength() {
        return xmlContent.length;
    }

    public int getSha256Length() {
        return sha256.length;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof InvoiceTransferFrame that)) {
            return false;
        }
        return Objects.equals(filename, that.filename)
                && Arrays.equals(xmlContent, that.xmlContent)
                && Arrays.equals(sha256, that.sha256);
    }

    @Override
    public int hashCode() {
        int result = Objects.hash(filename);
        result = 31 * result + Arrays.hashCode(xmlContent);
        result = 31 * result + Arrays.hashCode(sha256);
        return result;
    }

    @Override
    public String toString() {
        return "InvoiceTransferFrame{"
                + "filename='" + filename + '\''
                + ", xmlContentLength=" + xmlContent.length
                + ", sha256Length=" + sha256.length
                + '}';
    }
}
