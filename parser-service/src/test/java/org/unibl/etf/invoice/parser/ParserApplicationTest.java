package org.unibl.etf.invoice.parser;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.unibl.etf.invoice.parser.config.ParserConfig;

class ParserApplicationTest {
    private static final String RABBITMQ_PASSWORD_KEY = "rabbitmq.password";
    private static final String REDIS_PASSWORD_KEY = "redis.password";

    private String previousRabbitPassword;
    private String previousRedisPassword;

    @BeforeEach
    void saveSystemProperties() {
        previousRabbitPassword = System.getProperty(RABBITMQ_PASSWORD_KEY);
        previousRedisPassword = System.getProperty(REDIS_PASSWORD_KEY);
        System.clearProperty(RABBITMQ_PASSWORD_KEY);
        System.clearProperty(REDIS_PASSWORD_KEY);
    }

    @AfterEach
    void restoreSystemProperties() {
        restore(RABBITMQ_PASSWORD_KEY, previousRabbitPassword);
        restore(REDIS_PASSWORD_KEY, previousRedisPassword);
    }

    @Test
    void shutdownClosesTcpPublisherRedisThenReleasesLatch() throws Exception {
        List<String> events = new ArrayList<>();
        RecordingResource tcp = new RecordingResource("tcp", events);
        RecordingResource publisher = new RecordingResource("publisher", events);
        RecordingCloseable redis = new RecordingCloseable("redis", events);
        CountDownLatch latch = new CountDownLatch(1);
        ParserApplication.ParserServiceRuntime runtime = new ParserApplication.ParserServiceRuntime(
                () -> tcp,
                publisher,
                redis,
                latch);

        runtime.start();
        runtime.close();
        runtime.close();

        assertEquals(List.of(
                "publisher:start",
                "tcp:start",
                "tcp:close",
                "publisher:close",
                "redis:close"), events);
        assertEquals(0, latch.getCount());
    }

    @Test
    void partialStartupFailureClosesPreviouslyCreatedResources() {
        List<String> events = new ArrayList<>();
        RecordingResource tcp = new RecordingResource("tcp", events);
        tcp.startFailure = new Exception("tcp failed");
        RecordingResource publisher = new RecordingResource("publisher", events);
        RecordingCloseable redis = new RecordingCloseable("redis", events);
        CountDownLatch latch = new CountDownLatch(1);
        ParserApplication.ParserServiceRuntime runtime = new ParserApplication.ParserServiceRuntime(
                () -> tcp,
                publisher,
                redis,
                latch);

        assertThrows(Exception.class, runtime::start);

        assertEquals(List.of(
                "publisher:start",
                "tcp:start",
                "tcp:close",
                "publisher:close",
                "redis:close"), events);
        assertEquals(0, latch.getCount());
    }

    @Test
    void parserConfigTextDoesNotContainCredentials() {
        System.setProperty(RABBITMQ_PASSWORD_KEY, "rabbit-secret");
        System.setProperty(REDIS_PASSWORD_KEY, "redis-secret");

        String text = new ParserConfig().toString();

        assertFalse(text.contains("rabbit-secret"));
        assertFalse(text.contains("redis-secret"));
        assertTrue(text.contains("rabbitMqPasswordPresent=true"));
        assertTrue(text.contains("redisPasswordPresent=true"));
    }

    private static void restore(String key, String value) {
        if (value == null) {
            System.clearProperty(key);
        } else {
            System.setProperty(key, value);
        }
    }

    private static final class RecordingResource implements ParserApplication.StartableResource {
        private final String name;
        private final List<String> events;
        private Exception startFailure;

        private RecordingResource(String name, List<String> events) {
            this.name = name;
            this.events = events;
        }

        @Override
        public void start() throws Exception {
            events.add(name + ":start");
            if (startFailure != null) {
                throw startFailure;
            }
        }

        @Override
        public void close() {
            events.add(name + ":close");
        }
    }

    private static final class RecordingCloseable implements AutoCloseable {
        private final String name;
        private final List<String> events;

        private RecordingCloseable(String name, List<String> events) {
            this.name = name;
            this.events = events;
        }

        @Override
        public void close() {
            events.add(name + ":close");
        }
    }
}
