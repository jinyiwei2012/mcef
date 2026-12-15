package com.cinemamod.mcef;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MCEFHttpRangeDownloadTest {
    private static final int CONTENT_SIZE = 64 * 1024;

    @TempDir
    Path tempDirectory;

    @Test
    void downloadsWithRangesWhenServerSupportsThem() throws Exception {
        byte[] content = randomContent();
        List<String> rangeRequests = new ArrayList<>();
        HttpServer server = startServer(exchange -> {
            try {
                String range = exchange.getRequestHeaders().getFirst("Range");
                if ("HEAD".equals(exchange.getRequestMethod())) {
                    exchange.getResponseHeaders().set("Accept-Ranges", "bytes");
                    exchange.getResponseHeaders().set("Content-Length", Integer.toString(content.length));
                    exchange.sendResponseHeaders(200, -1);
                    return;
                }
                if (range != null) {
                    synchronized (rangeRequests) {
                        rangeRequests.add(range);
                    }
                    int[] bounds = parseRange(range);
                    int length = bounds[1] - bounds[0] + 1;
                    exchange.getResponseHeaders().set("Content-Range",
                            "bytes " + bounds[0] + "-" + bounds[1] + "/" + content.length);
                    exchange.sendResponseHeaders(206, length);
                    exchange.getResponseBody().write(content, bounds[0], length);
                    return;
                }
                exchange.sendResponseHeaders(200, content.length);
                exchange.getResponseBody().write(content);
            } finally {
                exchange.close();
            }
        });
        try {
            Path output = tempDirectory.resolve("multi.tar.gz");
            String hash = MCEFHttpRangeDownload.downloadFileMulti(url(server), output, content.length, 4);

            assertEquals(expectedHash(content), hash);
            assertArrayEquals(content, Files.readAllBytes(output));
            synchronized (rangeRequests) {
                assertEquals(4, rangeRequests.size());
            }
        } finally {
            server.stop(0);
        }
    }

    @Test
    void fallsBackToSingleConnectionWhenOneRangeFailsWhileAnotherIsStillReading() throws Exception {
        byte[] content = randomContent();
        CountDownLatch slowRangeStarted = new CountDownLatch(1);
        CountDownLatch releaseSlowRange = new CountDownLatch(1);
        AtomicInteger fullDownloads = new AtomicInteger();
        HttpServer server = startServer(exchange -> {
            try {
                String range = exchange.getRequestHeaders().getFirst("Range");
                if ("HEAD".equals(exchange.getRequestMethod())) {
                    exchange.getResponseHeaders().set("Accept-Ranges", "bytes");
                    exchange.getResponseHeaders().set("Content-Length", Integer.toString(content.length));
                    exchange.sendResponseHeaders(200, -1);
                    return;
                }
                if (range != null) {
                    int[] bounds = parseRange(range);
                    if (bounds[0] == 0) {
                        awaitQuietly(slowRangeStarted, 2, TimeUnit.SECONDS);
                        exchange.sendResponseHeaders(500, -1);
                        return;
                    }
                    slowRangeStarted.countDown();
                    awaitQuietly(releaseSlowRange, 5, TimeUnit.SECONDS);
                    int length = bounds[1] - bounds[0] + 1;
                    exchange.getResponseHeaders().set("Content-Range",
                            "bytes " + bounds[0] + "-" + bounds[1] + "/" + content.length);
                    exchange.sendResponseHeaders(206, length);
                    try {
                        exchange.getResponseBody().write(content, bounds[0], length);
                    } catch (IOException ignored) {
                    }
                    return;
                }
                fullDownloads.incrementAndGet();
                exchange.sendResponseHeaders(200, content.length);
                exchange.getResponseBody().write(content);
            } finally {
                exchange.close();
            }
        });
        try {
            Path output = tempDirectory.resolve("fallback.tar.gz");
            String hash = MCEFHttpRangeDownload.downloadFileMulti(url(server), output, content.length, 2);

            assertEquals(expectedHash(content), hash);
            assertArrayEquals(content, Files.readAllBytes(output));
            assertEquals(1, fullDownloads.get());
            assertEquals(0, slowRangeStarted.getCount());

            releaseSlowRange.countDown();
            Thread.sleep(200);
            assertArrayEquals(content, Files.readAllBytes(output),
                    "a late range worker must not alter the fallback output file");
        } finally {
            releaseSlowRange.countDown();
            server.stop(0);
        }
    }

    private static HttpServer startServer(com.sun.net.httpserver.HttpHandler handler) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.setExecutor(Executors.newFixedThreadPool(4, runnable -> {
            Thread thread = new Thread(runnable, "test-http-server");
            thread.setDaemon(true);
            return thread;
        }));
        server.createContext("/archive.tar.gz", handler);
        server.start();
        return server;
    }

    private static String url(HttpServer server) {
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/archive.tar.gz";
    }

    private static byte[] randomContent() {
        byte[] content = new byte[CONTENT_SIZE];
        new Random(42).nextBytes(content);
        return content;
    }

    private static String expectedHash(byte[] content) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        return MCEFSha256.toHex(digest.digest(content)).toUpperCase(Locale.ROOT);
    }

    private static int[] parseRange(String range) {
        String value = range.substring("bytes=".length());
        int dash = value.indexOf('-');
        return new int[]{
                Integer.parseInt(value.substring(0, dash)),
                Integer.parseInt(value.substring(dash + 1))
        };
    }

    private static void awaitQuietly(CountDownLatch latch, long timeout, TimeUnit unit) {
        try {
            latch.await(timeout, unit);
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
        }
    }
}
