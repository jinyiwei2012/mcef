/*
 *     MCEF (Minecraft Chromium Embedded Framework)
 *     Copyright (C) 2023 CinemaMod Group
 *
 *     This library is free software; you can redistribute it and/or
 *     modify it under the terms of the GNU Lesser General Public
 *     License as published by the Free Software Foundation; either
 *     version 2.1 of the License, or (at your option) any later version.
 *
 *     This library is distributed in the hope that it will be useful,
 *     but WITHOUT ANY WARRANTY; without even the implied warranty of
 *     MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the GNU
 *     Lesser General Public License for more details.
 *
 *     You should have received a copy of the GNU Lesser General Public
 *     License along with this library; if not, write to the Free Software
 *     Foundation, Inc., 51 Franklin Street, Fifth Floor, Boston, MA  02110-1301
 *     USA
 */

package com.cinemamod.mcef;

import com.cinemamod.mcef.internal.MCEFDownloadListener;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.net.HttpURLConnection;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicLong;

/** HTTP transport and retry helpers for java-cef downloads. */
final class MCEFHttpFetcher {
    private static final int BUFFER_SIZE = 8192;
    private static final int CONNECT_TIMEOUT_MS = 15_000;
    private static final int READ_TIMEOUT_MS = 30_000;
    private static final int MAX_CHECKSUM_BYTES = 4096;
    private static final int MAX_REDIRECTS = 5;
    private static final int MAX_DOWNLOAD_ATTEMPTS = 3;
    private static final long RETRY_BACKOFF_MS = 200;
    private static final long MAX_RETRY_BACKOFF_MS = 10_000;

    private MCEFHttpFetcher() {
    }

    private static byte[] downloadBytes(String urlString, int maximumBytes, boolean requireHttps) throws IOException {
        HttpURLConnection connection = openConnection(urlString, requireHttps);
        try {
            checkResponse(connection, urlString);
            if (requireHttps && !"https".equalsIgnoreCase(connection.getURL().getProtocol())) {
                throw new IOException("The java-cef checksum redirect target must use HTTPS: " + connection.getURL());
            }
            try (InputStream input = new BufferedInputStream(connection.getInputStream());
                 ByteArrayOutputStream output = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[BUFFER_SIZE];
                int count;
                while ((count = input.read(buffer)) != -1) {
                    if (output.size() + count > maximumBytes) {
                        throw new MCEFSha256.MalformedChecksumException(
                                "Checksum content exceeds " + maximumBytes + " bytes");
                    }
                    output.write(buffer, 0, count);
                }
                verifyContentLength(connection, output.size(), urlString);
                return output.toByteArray();
            }
        } catch (IOException exception) {
            throw new IOException("Failed to download " + urlString, exception);
        } finally {
            connection.disconnect();
        }
    }

    static String downloadFile(String urlString, Path outputFile, long maximumBytes) throws IOException {
        HttpURLConnection connection = openConnection(urlString, false);
        try {
            MCEF.getLogger().info("Downloading {} -> {}", urlString, outputFile.toAbsolutePath());
            checkResponse(connection, urlString);
            long contentLength = connection.getContentLengthLong();
            long downloaded = 0;
            MessageDigest digest = MCEFSha256.newDigest();
            try (InputStream input = new BufferedInputStream(connection.getInputStream());
                 OutputStream output = new BufferedOutputStream(Files.newOutputStream(outputFile))) {
                byte[] buffer = new byte[BUFFER_SIZE];
                int count;
                while ((count = input.read(buffer)) != -1) {
                    output.write(buffer, 0, count);
                    digest.update(buffer, 0, count);
                    downloaded += count;
                    if (downloaded > maximumBytes) {
                        throw new IOException("Downloaded java-cef archive exceeds " + maximumBytes + " bytes");
                    }
                    if (contentLength > 0) {
                        MCEFDownloadListener.INSTANCE.setProgress((float) downloaded / contentLength);
                    }
                }
            }
            try {
                verifyContentLength(connection, downloaded, urlString);
            } catch (IOException exception) {
                if (connection.getContentLengthLong() > downloaded) {
                    EOFException truncated = new EOFException("Truncated response from " + urlString);
                    truncated.initCause(exception);
                    throw truncated;
                }
                throw exception;
            }
            return MCEFSha256.toHex(digest.digest());
        } catch (IOException exception) {
            throw new IOException("Failed to download " + urlString, exception);
        } finally {
            connection.disconnect();
        }
    }

    /**
     * Quickly checks that a source can deliver the first bytes of an archive. A source that
     * stalls on a large file often still answers HEAD requests, so a small range probe is a
     * better health signal than a HEAD.
     */
    static boolean probe(String urlString, long probeBytes, int timeoutMs) {
        HttpURLConnection connection = null;
        try {
            connection = openConnection(urlString, false, timeoutMs, timeoutMs,
                    "GET", Map.of("Range", "bytes=0-" + Math.max(0L, probeBytes - 1L)));
            int status = connection.getResponseCode();
            if (status != HttpURLConnection.HTTP_OK && status != 206) {
                return false;
            }
            long target = probeBytes;
            long contentLength = connection.getContentLengthLong();
            if (contentLength >= 0) {
                target = Math.min(probeBytes, contentLength);
            }
            if (target <= 0) {
                return false;
            }
            long deadline = System.currentTimeMillis() + timeoutMs;
            long read = 0L;
            try (InputStream input = new BufferedInputStream(connection.getInputStream())) {
                byte[] buffer = new byte[BUFFER_SIZE];
                while (read < target) {
                    if (System.currentTimeMillis() > deadline) {
                        return false;
                    }
                    int count = input.read(buffer, 0, (int) Math.min(buffer.length, target - read));
                    if (count < 0) {
                        break;
                    }
                    read += count;
                }
            }
            return read >= target;
        } catch (IOException error) {
            MCEF.getLogger().debug("java-cef source probe failed for {}: {}", urlString, error.toString());
            return false;
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    /**
     * Downloads an archive with several range connections. Falls back to the single-connection
     * path when the server does not support ranges, the size is unknown, or any part fails.
     */
    static String downloadFileMulti(String urlString, Path outputFile, long maximumBytes, int threads)
            throws IOException {
        if (threads <= 1) {
            return downloadFile(urlString, outputFile, maximumBytes);
        }
        long length = contentLength(urlString);
        if (length <= 0 || length > maximumBytes || !supportsRanges(urlString)) {
            return downloadFile(urlString, outputFile, maximumBytes);
        }
        MCEF.getLogger().info("Multi-part download {} ({} bytes, {} parts)", urlString, length, threads);
        try (RandomAccessFile randomAccessFile = new RandomAccessFile(outputFile.toFile(), "rw")) {
            randomAccessFile.setLength(length);
        }
        AtomicLong downloaded = new AtomicLong();
        ExecutorService executor = Executors.newFixedThreadPool(threads, runnable -> {
            Thread thread = new Thread(runnable, "mcef-download-part");
            thread.setDaemon(true);
            return thread;
        });
        List<Future<?>> futures = new ArrayList<>();
        long partSize = (length + threads - 1) / threads;
        try (FileChannel channel = FileChannel.open(outputFile, StandardOpenOption.WRITE)) {
            for (int index = 0; index < threads; index++) {
                long start = index * partSize;
                long end = Math.min(length - 1, start + partSize - 1);
                if (start > end) {
                    break;
                }
                long partStart = start;
                long partEnd = end;
                futures.add(executor.submit(() -> {
                    downloadRange(urlString, channel, partStart, partEnd, downloaded, length);
                    return null;
                }));
            }
            for (Future<?> future : futures) {
                future.get();
            }
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            for (Future<?> future : futures) {
                future.cancel(true);
            }
            executor.shutdownNow();
            deleteQuietly(outputFile);
            throw new IOException("Interrupted while downloading " + urlString, error);
        } catch (Exception error) {
            for (Future<?> future : futures) {
                future.cancel(true);
            }
            executor.shutdownNow();
            deleteQuietly(outputFile);
            MCEF.getLogger().warn("Multi-part download failed, falling back to single connection", error);
            return downloadFile(urlString, outputFile, maximumBytes);
        } finally {
            executor.shutdown();
        }
        return MCEFSha256.sha256(outputFile);
    }

    private static void downloadRange(String urlString, FileChannel channel, long start, long end,
                                      AtomicLong downloaded, long total) throws IOException {
        HttpURLConnection connection = openConnection(urlString, false, CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS,
                "GET", Map.of("Range", "bytes=" + start + "-" + end));
        try {
            int status = connection.getResponseCode();
            if (status != 206) {
                throw new IOException("Range request rejected with HTTP " + status + " for " + urlString);
            }
            long position = start;
            try (InputStream input = new BufferedInputStream(connection.getInputStream())) {
                byte[] buffer = new byte[BUFFER_SIZE];
                int count;
                while ((count = input.read(buffer)) != -1) {
                    channel.write(ByteBuffer.wrap(buffer, 0, count), position);
                    position += count;
                    long done = downloaded.addAndGet(count);
                    MCEFDownloadListener.INSTANCE.setProgress((float) done / total);
                }
            }
            if (position != end + 1) {
                throw new IOException("Short range response for " + urlString + ": expected "
                        + (end - start + 1) + " bytes, got " + (position - start));
            }
        } finally {
            connection.disconnect();
        }
    }

    private static long contentLength(String urlString) {
        HttpURLConnection connection = null;
        try {
            connection = openConnection(urlString, false, CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS, "HEAD", Map.of());
            if (connection.getResponseCode() != HttpURLConnection.HTTP_OK) {
                return -1L;
            }
            return connection.getContentLengthLong();
        } catch (IOException error) {
            return -1L;
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    private static boolean supportsRanges(String urlString) {
        HttpURLConnection connection = null;
        try {
            connection = openConnection(urlString, false, CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS, "HEAD", Map.of());
            if (connection.getResponseCode() != HttpURLConnection.HTTP_OK) {
                return false;
            }
            String acceptRanges = connection.getHeaderField("Accept-Ranges");
            return acceptRanges != null && acceptRanges.toLowerCase(Locale.ROOT).contains("bytes");
        } catch (IOException error) {
            return false;
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    private static void deleteQuietly(Path path) {
        try {
            Files.deleteIfExists(path);
        } catch (IOException ignored) {
        }
    }

    static String downloadChecksum(String urlString, boolean allowInsecureChecksumForTests) throws IOException {
        requireTrustedChecksumUrl(urlString, allowInsecureChecksumForTests);
        byte[] content = downloadBytes(urlString, MAX_CHECKSUM_BYTES, !allowInsecureChecksumForTests);
        String decoded = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(content))
                .toString();
        return MCEFSha256.parseChecksum(decoded);
    }

    private static void requireTrustedChecksumUrl(String urlString, boolean allowInsecureForTests) throws IOException {
        URL url = new URL(urlString);
        if (!"https".equalsIgnoreCase(url.getProtocol()) && !allowInsecureForTests) {
            throw new IOException("The java-cef checksum endpoint must use HTTPS: " + urlString);
        }
    }

    static <T> T retryTransient(IoOperation<T> operation) throws IOException {
        IOException lastFailure = null;
        long backoffMs = RETRY_BACKOFF_MS;
        for (int attempt = 1; attempt <= MAX_DOWNLOAD_ATTEMPTS; attempt++) {
            try {
                return operation.run();
            } catch (MCEFSha256.MalformedChecksumException exception) {
                throw exception;
            } catch (IOException exception) {
                if (!isTransientNetworkFailure(exception) || attempt == MAX_DOWNLOAD_ATTEMPTS) {
                    throw exception;
                }
                lastFailure = exception;
                MCEF.getLogger().warn("Transient failure on attempt {}/{} for java-cef download, retrying in {}ms",
                        attempt, MAX_DOWNLOAD_ATTEMPTS, backoffMs, exception);
                try {
                    Thread.sleep(backoffMs);
                } catch (InterruptedException interruptedException) {
                    Thread.currentThread().interrupt();
                    throw new IOException("Interrupted while retrying java-cef download", interruptedException);
                }
                // Exponential backoff capped at MAX_RETRY_BACKOFF_MS
                backoffMs = Math.min(backoffMs * 2, MAX_RETRY_BACKOFF_MS);
            }
        }
        throw lastFailure;
    }

    private static boolean isTransientNetworkFailure(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof SocketTimeoutException || cause instanceof SocketException
                    || cause instanceof EOFException) {
                return true;
            }
            // Check for HTTP 5xx server errors in the message
            if (cause instanceof IOException && cause.getMessage() != null) {
                String message = cause.getMessage();
                if (message.contains("HTTP 5") || message.contains("HTTP/1") && message.contains(" 5")) {
                    return true;
                }
            }
        }
        return false;
    }

    @FunctionalInterface
    interface IoOperation<T> {
        T run() throws IOException;
    }

    private static HttpURLConnection openConnection(String urlString, boolean requireHttps) throws IOException {
        return openConnection(urlString, requireHttps, CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS);
    }

    private static HttpURLConnection openConnection(String urlString, boolean requireHttps,
                                                    int connectTimeoutMs, int readTimeoutMs) throws IOException {
        return openConnection(urlString, requireHttps, connectTimeoutMs, readTimeoutMs, "GET", Map.of());
    }

    private static HttpURLConnection openConnection(String urlString, boolean requireHttps,
                                                    int connectTimeoutMs, int readTimeoutMs,
                                                    String method, Map<String, String> headers) throws IOException {
        URL current = new URL(urlString);
        Set<String> visited = new HashSet<>();
        for (int redirects = 0; redirects <= MAX_REDIRECTS; redirects++) {
            if (requireHttps && !"https".equalsIgnoreCase(current.getProtocol())) {
                throw new IOException("The java-cef checksum redirect target must use HTTPS: " + current);
            }
            if (!visited.add(current.toExternalForm())) {
                throw new IOException("Redirect loop while downloading " + urlString);
            }
            HttpURLConnection connection = (HttpURLConnection) current.openConnection();
            connection.setConnectTimeout(connectTimeoutMs);
            connection.setReadTimeout(readTimeoutMs);
            connection.setInstanceFollowRedirects(false);
            connection.setRequestMethod(method);
            for (Map.Entry<String, String> header : headers.entrySet()) {
                connection.setRequestProperty(header.getKey(), header.getValue());
            }
            int status;
            try {
                status = connection.getResponseCode();
            } catch (IOException exception) {
                connection.disconnect();
                throw exception;
            }
            if (status < 300 || status > 399) {
                return connection;
            }
            String location = connection.getHeaderField("Location");
            connection.disconnect();
            if (location == null || location.isBlank()) {
                throw new IOException("Redirect without Location while downloading " + urlString);
            }
            current = new URL(current, location);
        }
        throw new IOException("Too many redirects while downloading " + urlString);
    }

    private static void checkResponse(HttpURLConnection connection, String urlString) throws IOException {
        int responseCode = connection.getResponseCode();
        if (responseCode != HttpURLConnection.HTTP_OK) {
            throw new IOException("HTTP " + responseCode + " while downloading " + urlString);
        }
        String contentEncoding = connection.getContentEncoding();
        if (contentEncoding != null && !contentEncoding.equalsIgnoreCase("identity")) {
            throw new IOException("Unsupported content encoding " + contentEncoding + " from " + urlString);
        }
    }

    private static void verifyContentLength(HttpURLConnection connection, long actualLength, String urlString)
            throws IOException {
        long expectedLength = connection.getContentLengthLong();
        if (expectedLength >= 0 && actualLength != expectedLength) {
            throw new IOException("Truncated response from " + urlString + ": expected " + expectedLength
                    + " bytes, received " + actualLength);
        }
    }
}
