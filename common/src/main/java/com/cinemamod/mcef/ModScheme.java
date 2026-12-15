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

import com.mojang.logging.LogUtils;
import org.cef.callback.CefCallback;
import org.cef.handler.CefResourceHandler;
import org.cef.misc.IntRef;
import org.cef.misc.StringRef;
import org.cef.network.CefRequest;
import org.cef.network.CefResponse;
import org.slf4j.Logger;

import java.io.IOException;
import java.io.InputStream;
import java.util.Locale;

// https://github.com/CinemaMod/mcef/blob/master-1.19.2/src/main/java/net/montoyo/mcef/example/ModScheme.java
public class ModScheme implements CefResourceHandler {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final int STATUS_OK = 200;
    private static final int STATUS_NOT_FOUND = 404;

    /** Opens a resource from a mod's {@code /assets/<mod>/html} directory. */
    @FunctionalInterface
    interface ResourceProvider {
        InputStream open(String mod, String location) throws IOException;
    }

    private String contentType = null;
    private InputStream is = null;
    private int status = STATUS_OK;
    private String statusText = "OK";

    private final String url;
    private final ResourceProvider resourceProvider;

    public ModScheme(String url) {
        this(url, ModScheme::openDefaultResource);
    }

    ModScheme(String url, ResourceProvider resourceProvider) {
        this.url = url;
        this.resourceProvider = resourceProvider;
    }

    private static InputStream openDefaultResource(String mod, String location) {
        ClassLoader classLoader = ModScheme.class.getClassLoader();
        InputStream input = classLoader.getResourceAsStream(resourcePath(mod, location));
        if (input == null) {
            String lowerMod = mod.toLowerCase(Locale.US);
            String lowerLocation = location.toLowerCase(Locale.US);
            if (!lowerMod.equals(mod) || !lowerLocation.equals(location)) {
                input = classLoader.getResourceAsStream(resourcePath(lowerMod, lowerLocation));
            }
        }
        return input;
    }

    private static String resourcePath(String mod, String location) {
        // ClassLoader resource names are relative to the classpath root (no leading slash).
        return "assets/" + mod + "/html/" + location;
    }

    @Override
    public boolean processRequest(CefRequest cefRequest, CefCallback cefCallback) {
        closeStream();
        status = STATUS_OK;
        statusText = "OK";
        contentType = null;

        if (!url.startsWith("mod://")) {
            LOGGER.warn("Invalid URL: {}", url);
            cefCallback.cancel();
            return false;
        }
        String resource = url.substring("mod://".length());

        int pos = resource.indexOf('/');
        if (pos < 0) {
            cefCallback.cancel();
            return false;
        }

        String mod = removeSlashes(resource.substring(0, pos));
        String loc = removeSlashes(resource.substring(pos + 1));

        if (!isSafeModId(mod) || !isSafeResourcePath(loc)) {
            LOGGER.warn("Invalid URL: {}", url);
            cefCallback.cancel();
            return false;
        }

        try {
            is = resourceProvider.open(mod, loc);
        } catch (IOException | RuntimeException error) {
            LOGGER.warn("Failed to open resource: {}", url, error);
            is = null;
        }
        if (is == null) {
            // Answering with a real 404 keeps the request "handled", so the page can react to the
            // missing resource instead of seeing a failed navigation.
            LOGGER.warn("Resource not found: {}", url);
            status = STATUS_NOT_FOUND;
            statusText = "Not Found";
            cefCallback.Continue();
            return true;
        }

        pos = loc.lastIndexOf('.');
        if (pos >= 0 && pos < loc.length() - 1) {
            contentType = MIMEUtil.mimeFromExtension(loc.substring(pos + 1));
        }

        cefCallback.Continue();
        return true;
    }

    private static boolean isSafeModId(String mod) {
        return !mod.isEmpty() && mod.charAt(0) != '.' && mod.indexOf('\\') < 0 && mod.indexOf('/') < 0;
    }

    private static boolean isSafeResourcePath(String loc) {
        if (loc.isEmpty() || loc.charAt(0) == '.' || loc.indexOf('\\') >= 0) {
            return false;
        }
        for (String segment : loc.split("/", -1)) {
            if (segment.isEmpty() || segment.equals(".") || segment.equals("..")) {
                return false;
            }
        }
        return true;
    }

    private String removeSlashes(String loc) {
        int i = 0;
        while (i < loc.length() && loc.charAt(i) == '/')
            i++;

        return loc.substring(i);
    }

    int status() {
        return status;
    }

    String statusText() {
        return statusText;
    }

    String contentType() {
        return contentType;
    }

    @Override
    public void getResponseHeaders(CefResponse cefResponse, IntRef contentLength, StringRef redir) {
        if (contentType != null)
            cefResponse.setMimeType(contentType);

        cefResponse.setStatus(status);
        cefResponse.setStatusText(statusText);
        // Streaming response: CEF reads until readResponse() returns false when length is -1.
        contentLength.set(-1);
    }

    @Override
    public boolean readResponse(byte[] output, int bytesToRead, IntRef bytesRead, CefCallback cefCallback) {
        if (is == null) {
            // Nothing to stream: the response is empty (e.g. the 404 above).
            bytesRead.set(0);
            return false;
        }

        try {
            int ret = is.read(output, 0, bytesToRead);
            if (ret <= 0) {
                closeStream();
                // 0 bytes read indicates to CEF/JCEF that there is no more data to read
                bytesRead.set(0);
                return false;
            }

            // tell CEF/JCEF how many bytes were read
            bytesRead.set(ret);
            return true;
        } catch (IOException e) {
            LOGGER.error("Failed to read response for URL: {}", url, e);
            bytesRead.set(0);
            closeStream();
            return false;
        }
    }

    @Override
    public void cancel() {
        closeStream();
    }

    private void closeStream() {
        if (is != null) {
            try {
                is.close();
            } catch (IOException ignored) {
            }
            is = null;
        }
    }
}
