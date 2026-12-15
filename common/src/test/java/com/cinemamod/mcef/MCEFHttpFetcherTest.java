package com.cinemamod.mcef;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.SocketException;
import java.net.SocketTimeoutException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
}
