package com.cinemamod.mcef;

import org.cef.callback.CefCallback;
import org.cef.misc.IntRef;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ModSchemeTest {
    @Test
    void servesResourceThroughProviderWithMimeTypeAndStreaming() throws IOException {
        List<String> requested = new ArrayList<>();
        TrackingInputStream stream = new TrackingInputStream("hello world".getBytes(StandardCharsets.UTF_8), false);
        ModScheme scheme = new ModScheme("mod://MyMod/Index.HTML", (mod, path) -> {
            requested.add(mod + ":" + path);
            return stream;
        });
        FakeCallback callback = new FakeCallback();

        assertTrue(scheme.processRequest(null, callback));
        assertTrue(callback.continued);
        assertFalse(callback.cancelled);
        assertEquals(List.of("MyMod:Index.HTML"), requested);
        assertEquals(200, scheme.status());
        assertEquals("OK", scheme.statusText());
        assertEquals("text/html", scheme.contentType());

        IntRef bytesRead = new IntRef();
        byte[] output = new byte[5];
        assertTrue(scheme.readResponse(output, output.length, bytesRead, callback));
        assertEquals(5, bytesRead.get());
        assertEquals("hello", new String(output, StandardCharsets.UTF_8));

        assertTrue(scheme.readResponse(output, output.length, bytesRead, callback));
        assertEquals(5, bytesRead.get());
        assertEquals(" worl", new String(output, StandardCharsets.UTF_8));
        assertTrue(scheme.readResponse(output, output.length, bytesRead, callback));
        assertEquals(1, bytesRead.get());
        assertEquals("d", new String(output, 0, bytesRead.get(), StandardCharsets.UTF_8));
        assertFalse(scheme.readResponse(output, output.length, bytesRead, callback));
        assertEquals(0, bytesRead.get());
        assertTrue(stream.closed);
    }

    @Test
    void missingResourceAnswersWith404() {
        ModScheme scheme = new ModScheme("mod://example/missing.js", (mod, path) -> null);
        FakeCallback callback = new FakeCallback();

        assertTrue(scheme.processRequest(null, callback));
        assertTrue(callback.continued);
        assertEquals(404, scheme.status());
        assertEquals("Not Found", scheme.statusText());

        IntRef bytesRead = new IntRef(-1);
        assertFalse(scheme.readResponse(new byte[8], 8, bytesRead, callback));
        assertEquals(0, bytesRead.get());
    }

    @Test
    void providerIoFailureAnswersWith404() {
        ModScheme scheme = new ModScheme("mod://example/file.css", (mod, path) -> {
            throw new IOException("cannot open");
        });
        FakeCallback callback = new FakeCallback();

        assertTrue(scheme.processRequest(null, callback));
        assertEquals(404, scheme.status());
    }

    @Test
    void providerRuntimeFailureAnswersWith404InsteadOfEscaping() {
        ModScheme scheme = new ModScheme("mod://example/file.css", (mod, path) -> {
            throw new IllegalStateException("provider boom");
        });
        FakeCallback callback = new FakeCallback();

        assertTrue(scheme.processRequest(null, callback));
        assertEquals(404, scheme.status());
        assertTrue(callback.continued);
    }

    @Test
    void rejectsUnsafeOrMalformedUrlsBeforeOpeningResources() {
        AtomicBoolean opened = new AtomicBoolean(false);
        List<String> urls = List.of(
                "http://example/index.html",
                "mod://example",
                "mod://example/../secret.html",
                "mod://example/a/../b.html",
                "mod://example/a\\b.html",
                "mod://example/.hidden",
                "mod://.hidden/index.html",
                "mod://../index.html");
        for (String url : urls) {
            ModScheme scheme = new ModScheme(url, (mod, path) -> {
                opened.set(true);
                return null;
            });
            FakeCallback callback = new FakeCallback();
            assertFalse(scheme.processRequest(null, callback), url);
            assertTrue(callback.cancelled, url);
            assertFalse(callback.continued, url);
        }
        assertFalse(opened.get());
    }

    @Test
    void readFailureClosesStreamAndReportsEndOfResponse() {
        TrackingInputStream stream = new TrackingInputStream(new byte[4], true);
        ModScheme scheme = new ModScheme("mod://example/file.txt", (mod, path) -> stream);
        FakeCallback callback = new FakeCallback();
        assertTrue(scheme.processRequest(null, callback));
        IntRef bytesRead = new IntRef(-1);
        assertFalse(scheme.readResponse(new byte[4], 4, bytesRead, callback));
        assertEquals(0, bytesRead.get());
        assertTrue(stream.closed);
    }

    @Test
    void defaultLookupFindsClasspathResourcesByExactPathAndNestedPath() throws IOException {
        assertEquals("case-ok", readAll(new ModScheme("mod://example/MixedCase.txt")));
        ModScheme nested = new ModScheme("mod://example/sub/nested.js");
        assertEquals("nested-ok", readAll(nested));
        assertEquals("text/javascript", nested.contentType());
    }

    @Test
    void defaultLookupFallsBackToLowercaseAuthorAndPath() throws IOException {
        ModScheme scheme = new ModScheme("mod://Example/LOWER.HTML");
        assertEquals("lower-ok", readAll(scheme));
        assertEquals(200, scheme.status());
    }

    @Test
    void defaultLookupAnswersWith404ForUnknownClasspathResource() {
        ModScheme scheme = new ModScheme("mod://example/does-not-exist.txt");
        FakeCallback callback = new FakeCallback();
        assertTrue(scheme.processRequest(null, callback));
        assertEquals(404, scheme.status());
    }

    private static String readAll(ModScheme scheme) throws IOException {
        FakeCallback callback = new FakeCallback();
        assertTrue(scheme.processRequest(null, callback));
        assertEquals(200, scheme.status());
        StringBuilder text = new StringBuilder();
        byte[] buffer = new byte[8];
        IntRef bytesRead = new IntRef();
        while (scheme.readResponse(buffer, buffer.length, bytesRead, callback)) {
            text.append(new String(buffer, 0, bytesRead.get(), StandardCharsets.UTF_8));
        }
        assertEquals(0, bytesRead.get());
        return text.toString();
    }

    private static final class TrackingInputStream extends InputStream {
        private final byte[] data;
        private final boolean failOnRead;
        private int position;
        private boolean closed;

        TrackingInputStream(byte[] data, boolean failOnRead) {
            this.data = data;
            this.failOnRead = failOnRead;
        }

        @Override
        public int read() throws IOException {
            if (failOnRead) {
                throw new IOException("read failed");
            }
            return position < data.length ? data[position++] & 0xFF : -1;
        }

        @Override
        public int read(byte[] buffer, int offset, int length) throws IOException {
            if (failOnRead) {
                throw new IOException("read failed");
            }
            if (position >= data.length) {
                return -1;
            }
            int count = Math.min(length, data.length - position);
            System.arraycopy(data, position, buffer, offset, count);
            position += count;
            return count;
        }

        @Override
        public void close() {
            closed = true;
        }
    }

    private static final class FakeCallback implements CefCallback {
        private boolean continued;
        private boolean cancelled;

        @Override
        public void Continue() {
            continued = true;
        }

        @Override
        public void cancel() {
            cancelled = true;
        }
    }
}
