package org.unibl.etf.invoice.common.security;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;

class Sha256UtilsTest {

    @Test
    void calculatesKnownSha256ForAbc() {
        byte[] expected = hexToBytes("ba7816bf8f01cfea414140de5dae2223"
                + "b00361a396177a9cb410ff61f20015ad");

        assertArrayEquals(expected, Sha256Utils.calculate(bytes("abc")));
    }

    @Test
    void sameInputProducesSameHash() {
        assertArrayEquals(Sha256Utils.calculate(bytes("same")), Sha256Utils.calculate(bytes("same")));
    }

    @Test
    void differentInputProducesDifferentHash() {
        byte[] first = Sha256Utils.calculate(bytes("first"));
        byte[] second = Sha256Utils.calculate(bytes("second"));

        assertFalse(java.security.MessageDigest.isEqual(first, second));
    }

    @Test
    void outputLengthIsExactlyThirtyTwoBytes() {
        assertEquals(Sha256Utils.SHA_256_LENGTH_BYTES, Sha256Utils.calculate(bytes("abc")).length);
    }

    @Test
    void matchesReturnsTrueForCorrectHash() {
        byte[] hash = Sha256Utils.calculate(bytes("abc"));

        assertTrue(Sha256Utils.matches(bytes("abc"), hash));
    }

    @Test
    void matchesReturnsFalseForIncorrectHash() {
        byte[] hash = Sha256Utils.calculate(bytes("abc"));
        hash[0] = (byte) (hash[0] + 1);

        assertFalse(Sha256Utils.matches(bytes("abc"), hash));
    }

    @Test
    void nullContentIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> Sha256Utils.calculate(null));
        assertThrows(IllegalArgumentException.class, () -> Sha256Utils.matches(null, new byte[32]));
    }

    @Test
    void nullExpectedHashIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> Sha256Utils.matches(bytes("abc"), null));
    }

    @Test
    void expectedHashWithInvalidLengthIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> Sha256Utils.matches(bytes("abc"), new byte[31]));
        assertThrows(IllegalArgumentException.class, () -> Sha256Utils.matches(bytes("abc"), new byte[33]));
    }

    @Test
    void returnedArraysAreIndependent() {
        byte[] first = Sha256Utils.calculate(bytes("abc"));
        byte[] second = Sha256Utils.calculate(bytes("abc"));

        assertNotSame(first, second);
        first[0] = (byte) (first[0] + 1);

        assertArrayEquals(hexToBytes("ba7816bf8f01cfea414140de5dae2223"
                + "b00361a396177a9cb410ff61f20015ad"), second);
    }

    private static byte[] bytes(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] hexToBytes(String value) {
        byte[] bytes = new byte[value.length() / 2];
        for (int i = 0; i < bytes.length; i++) {
            int index = i * 2;
            bytes[i] = (byte) Integer.parseInt(value.substring(index, index + 2), 16);
        }
        return bytes;
    }
}
