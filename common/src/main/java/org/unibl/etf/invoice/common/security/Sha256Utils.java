package org.unibl.etf.invoice.common.security;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

public final class Sha256Utils {
    public static final int SHA_256_LENGTH_BYTES = 32;
    private static final String SHA_256_ALGORITHM = "SHA-256";

    private Sha256Utils() {
    }

    public static byte[] calculate(byte[] content) {
        if (content == null) {
            throw new IllegalArgumentException("content must not be null");
        }

        try {
            return MessageDigest.getInstance(SHA_256_ALGORITHM).digest(content);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(SHA_256_ALGORITHM + " algorithm is not available", e);
        }
    }

    public static boolean matches(byte[] content, byte[] expectedHash) {
        if (expectedHash == null) {
            throw new IllegalArgumentException("expectedHash must not be null");
        }
        if (expectedHash.length != SHA_256_LENGTH_BYTES) {
            throw new IllegalArgumentException("expectedHash must contain exactly " + SHA_256_LENGTH_BYTES + " bytes");
        }

        return MessageDigest.isEqual(calculate(content), expectedHash);
    }
}
