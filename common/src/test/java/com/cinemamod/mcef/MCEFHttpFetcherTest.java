package com.cinemamod.mcef;

import org.junit.jupiter.api.Test;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import com.sun.net.httpserver.HttpServer;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MCEFHttpFetcherTest {
    @Test
    void classifiesServerErrorsAsTransientAndClientErrorsAsPermanent() {
        assertTrue(MCEFHttpFetcher.isTransientNetworkFailure(new MCEFHttpStatusException(500, "server error")));
        assertTrue(MCEFHttpFetcher.isTransientNetworkFailure(new MCEFHttpStatusException(503, "unavailable")));
        assertTrue(MCEFHttpFetcher.isTransientNetworkFailure(
                new IOException(new MCEFHttpStatusException(502, "bad gateway"))));
        assertFalse(MCEFHttpFetcher.isTransientNetworkFailure(new MCEFHttpStatusException(404, "not found")));
        assertFalse(MCEFHttpFetcher.isTransientNetworkFailure(
                new IOException("HTTP 500 while downloading something")));
    }

    @Test
    void stillTreatsSocketFailuresAsTransient() {
        assertTrue(MCEFHttpFetcher.isTransientNetworkFailure(new SocketTimeoutException("timeout")));
        assertTrue(MCEFHttpFetcher.isTransientNetworkFailure(new SocketException("reset")));
        assertTrue(MCEFHttpFetcher.isTransientNetworkFailure(new IOException(new SocketTimeoutException("timeout"))));
        assertFalse(MCEFHttpFetcher.isTransientNetworkFailure(new IOException("plain failure")));
    }

    @Test
    void statusExceptionCarriesCodeAndServerErrorRange() {
        MCEFHttpStatusException serverError = new MCEFHttpStatusException(599, "edge");
        assertEquals(599, serverError.statusCode());
        assertTrue(serverError.isServerError());
        assertFalse(new MCEFHttpStatusException(600, "out of range").isServerError());
        assertFalse(new MCEFHttpStatusException(499, "client").isServerError());
    }

    @Test
    void proxyTunnelServerErrorsBecomeTypedTransientExceptions() throws Exception {
        try (ServerSocket proxy = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            Thread responder = new Thread(() -> {
                try (Socket socket = proxy.accept()) {
                    BufferedReader reader = new BufferedReader(
                            new InputStreamReader(socket.getInputStream(), StandardCharsets.ISO_8859_1));
                    String line;
                    while ((line = reader.readLine()) != null && !line.isEmpty()) {
                        // consume CONNECT request headers
                    }
                    socket.getOutputStream().write(("HTTP/1.1 502 Bad Gateway\r\n"
                            + "Content-Length: 0\r\nConnection: close\r\n\r\n")
                            .getBytes(StandardCharsets.ISO_8859_1));
                    socket.getOutputStream().flush();
                } catch (IOException ignored) {
                }
            }, "test-proxy-responder");
            responder.setDaemon(true);
            responder.start();
            String oldHost = System.getProperty("https.proxyHost");
            String oldPort = System.getProperty("https.proxyPort");
            System.setProperty("https.proxyHost", "127.0.0.1");
            System.setProperty("https.proxyPort", Integer.toString(proxy.getLocalPort()));
            try {
                IOException error = assertThrows(IOException.class, () ->
                        MCEFHttpFetcher.openConnection("https://mcef.invalid/archive.tar.gz", false,
                                MCEFHttpFetcher.RequestOptions.get()));
                assertTrue(error instanceof MCEFHttpStatusException);
                assertEquals(502, ((MCEFHttpStatusException) error).statusCode());
                assertTrue(MCEFHttpFetcher.isTransientNetworkFailure(error));
            } finally {
                restoreProperty("https.proxyHost", oldHost);
                restoreProperty("https.proxyPort", oldPort);
                responder.join(2_000);
            }
        }
    }

    @Test
    void rejectsNonHttpProtocolsAndRedirectsAsIOException() throws Exception {
        IOException direct = assertThrows(IOException.class, () ->
                MCEFHttpFetcher.openConnection("file:///C:/Windows/win.ini", false,
                        MCEFHttpFetcher.RequestOptions.get()));
        assertTrue(direct.getMessage().contains("Unsupported URL protocol"));

        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            exchange.getResponseHeaders().set("Location", "file:///C:/Windows/win.ini");
            exchange.sendResponseHeaders(302, -1);
            exchange.close();
        });
        server.start();
        try {
            IOException redirect = assertThrows(IOException.class, () ->
                    MCEFHttpFetcher.openConnection("http://127.0.0.1:" + server.getAddress().getPort() + "/",
                            false, MCEFHttpFetcher.RequestOptions.get()));
            assertTrue(redirect.getMessage().contains("Unsupported URL protocol"));
        } finally {
            server.stop(0);
        }
    }

    private static void restoreProperty(String key, String oldValue) {
        if (oldValue == null) {
            System.clearProperty(key);
        } else {
            System.setProperty(key, oldValue);
        }
    }
}
