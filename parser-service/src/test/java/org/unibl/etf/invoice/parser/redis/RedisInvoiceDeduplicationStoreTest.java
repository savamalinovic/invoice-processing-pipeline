package org.unibl.etf.invoice.parser.redis;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class RedisInvoiceDeduplicationStoreTest {
    private RedisInvoiceDeduplicationStore store;

    @AfterEach
    void closeStore() {
        if (store != null) {
            store.close();
        }
    }

    @Test
    void nullInvoiceIdIsRejected() {
        store = store();

        assertThrows(IllegalArgumentException.class, () -> store.tryRegister(null));
        assertThrows(IllegalArgumentException.class, () -> store.remove(null));
    }

    @Test
    void blankInvoiceIdIsRejected() {
        store = store();

        assertThrows(IllegalArgumentException.class, () -> store.tryRegister("   "));
        assertThrows(IllegalArgumentException.class, () -> store.remove("   "));
    }

    @Test
    void closeIsIdempotent() {
        store = store();

        assertDoesNotThrow(store::close);
        assertDoesNotThrow(store::close);
    }

    @Test
    void operationAfterCloseIsRejected() {
        store = store();
        store.close();

        assertThrows(InvoiceDeduplicationException.class, () -> store.tryRegister("INV-1"));
        assertThrows(InvoiceDeduplicationException.class, () -> store.remove("INV-1"));
    }

    @Test
    void textualOutputDoesNotExposePassword() {
        store = store(Optional.of("secret-password"));

        String text = store.toString();

        assertFalse(text.contains("secret-password"));
        assertTrue(text.contains("passwordPresent=true"));
    }

    private static RedisInvoiceDeduplicationStore store() {
        return store(Optional.empty());
    }

    private static RedisInvoiceDeduplicationStore store(Optional<String> password) {
        return new RedisInvoiceDeduplicationStore(
                "127.0.0.1",
                6379,
                0,
                password,
                2000,
                2000,
                4,
                2,
                0,
                "invoice:dedup:test:");
    }
}
