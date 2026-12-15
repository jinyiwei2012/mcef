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
import java.net.HttpURLConnection;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.nio.ByteBuffer;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** HTTP transport and retry helpers for java-cef downloads. */
final class MCEFHttpFetcher {
    static final int BUFFER_SIZE = 8192;
    static final int CONNECT_TIMEOUT_MS = 15_000;
    static final int READ_TIMEOUT_MS = 30_000;
    private static final int MAX_CHECKSUM_BYTES = 4096;
    private static final int MAX_REDIRECTS = 5;
    private static final int MAX_DOWNLOAD_ATTEMPTS = 3;
    private static final long RETRY_BACKOFF_MS = 200;
    private static final long MAX_RETRY_BACKOFF_MS = 10_000;
    private static final Pattern PROXY_TUNNEL_HTTP_STATUS = Pattern.compile("HTTP/\\d(?:\\.\\d)?\\s+(\\d{3})");

    private MCEFHttpFetcher() {
    }

    record RequestOptions(int connectTimeoutMs, int readTimeoutMs, String method, Map<String, String> headers) {
        static RequestOptions get() {
            return new RequestOptions(CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS, "GET", Map.of());
        }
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

    static boolean isTransientNetworkFailure(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof MCEFHttpStatusException statusException) {
                return statusException.isServerError();
            }
            if (cause instanceof SocketTimeoutException || cause instanceof SocketException
                    || cause instanceof EOFException) {
                return true;
            }
        }
        return false;
    }

    @FunctionalInterface
    interface IoOperation<T> {
        T run() throws IOException;
    }

    private static HttpURLConnection openConnection(String urlString, boolean requireHttps) throws IOException {
        return openConnection(urlString, requireHttps, RequestOptions.get());
    }

    static HttpURLConnection openConnection(String urlString, boolean requireHttps, RequestOptions options)
            throws IOException {
        URL current = new URL(urlString);
        Set<String> visited = new HashSet<>();
        for (int redirects = 0; redirects <= MAX_REDIRECTS; redirects++) {
            HttpURLConnection connection = openSingleConnection(
                    urlString, current, requireHttps, options, visited);
            int status;
            try {
                status = connection.getResponseCode();
            } catch (IOException exception) {
                connection.disconnect();
                throw adaptProxyTunnelFailure(exception);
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

    private static HttpURLConnection openSingleConnection(String urlString, URL current, boolean requireHttps,
                                                           RequestOptions options, Set<String> visited)
            throws IOException {
        validateConnectionProtocol(current, requireHttps);
        if (!visited.add(current.toExternalForm())) {
            throw new IOException("Redirect loop while downloading " + urlString);
        }
        HttpURLConnection connection = (HttpURLConnection) current.openConnection();
        connection.setConnectTimeout(options.connectTimeoutMs());
        connection.setReadTimeout(options.readTimeoutMs());
        connection.setInstanceFollowRedirects(false);
        connection.setRequestMethod(options.method());
        for (Map.Entry<String, String> header : options.headers().entrySet()) {
            connection.setRequestProperty(header.getKey(), header.getValue());
        }
        return connection;
    }

    private static void validateConnectionProtocol(URL url, boolean requireHttps) throws IOException {
        String protocol = url.getProtocol().toLowerCase(Locale.ROOT);
        boolean http = "http".equals(protocol);
        boolean https = "https".equals(protocol);
        if (!http && !https) {
            throw new IOException("Unsupported URL protocol: " + url);
        }
        if (requireHttps && !https) {
            throw new IOException("The java-cef checksum redirect target must use HTTPS: " + url);
        }
    }

    /**
     * JDK's HTTPS-over-HTTP-proxy CONNECT failure throws a plain IOException such as
     * {@code Unable to tunnel through proxy. Proxy returns "HTTP/1.1 502 Bad Gateway"}. Adapt only
     * that exact JDK message (and only with a parseable HTTP status) back to a typed status
     * exception so transient proxy 5xx errors remain retryable.
     */
    static IOException adaptProxyTunnelFailure(IOException exception) {
        String message = exception.getMessage();
        if (message == null || !message.contains("Unable to tunnel through proxy")) {
            return exception;
        }
        Matcher matcher = PROXY_TUNNEL_HTTP_STATUS.matcher(message);
        if (!matcher.find()) {
            return exception;
        }
        int status;
        try {
            status = Integer.parseInt(matcher.group(1));
        } catch (NumberFormatException ignored) {
            return exception;
        }
        MCEFHttpStatusException adapted = new MCEFHttpStatusException(status,
                "Proxy tunnel failed with HTTP " + status + ": " + message);
        adapted.initCause(exception);
        return adapted;
    }

    private static void checkResponse(HttpURLConnection connection, String urlString) throws IOException {
        int responseCode = connection.getResponseCode();
        if (responseCode != HttpURLConnection.HTTP_OK) {
            throw new MCEFHttpStatusException(responseCode,
                    "HTTP " + responseCode + " while downloading " + urlString);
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
