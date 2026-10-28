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

import org.cef.CefClient;
import org.cef.CefSettings;
import org.cef.browser.CefBrowser;
import org.cef.browser.CefFrame;
import org.cef.callback.CefContextMenuParams;
import org.cef.callback.CefMenuModel;
import org.cef.handler.CefAudioHandler;
import org.cef.handler.CefContextMenuHandler;
import org.cef.handler.CefDisplayHandler;
import org.cef.handler.CefLoadHandler;
import org.cef.misc.CefAudioParameters;
import org.cef.misc.DataPointer;
import org.cef.network.CefRequest;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * A wrapper around {@link CefClient}.
 *
 * <p>CEF only keeps a single handler per handler interface, so this class registers itself as that
 * single handler and fans every event out to the additional handlers registered by callers. All
 * handlers of one interface receive each event in registration order.
 */
public class MCEFClient implements CefLoadHandler, CefContextMenuHandler, CefDisplayHandler, CefAudioHandler {
    private final CefClient handle;
    private final Map<Class<?>, List<?>> handlersByType = new HashMap<>();

    public MCEFClient(CefClient cefClient) {
        handle = cefClient;
        cefClient.addLoadHandler(this);
        cefClient.addContextMenuHandler(this);
        cefClient.addDisplayHandler(this);
        cefClient.addAudioHandler(this);
    }

    public CefClient getHandle() {
        return handle;
    }

    /**
     * Registers a handler for the given CEF handler interface, e.g.
     * {@code addHandler(CefLoadHandler.class, handler)}.
     */
    public <H> void addHandler(Class<H> handlerType, H handler) {
        handlersOf(handlerType).add(handler);
    }

    public void addLoadHandler(CefLoadHandler handler) {
        addHandler(CefLoadHandler.class, handler);
    }

    public void addContextMenuHandler(CefContextMenuHandler handler) {
        addHandler(CefContextMenuHandler.class, handler);
    }

    public void addDisplayHandler(CefDisplayHandler handler) {
        addHandler(CefDisplayHandler.class, handler);
    }

    public void addAudioHandler(CefAudioHandler handler) {
        addHandler(CefAudioHandler.class, handler);
    }

    @SuppressWarnings("unchecked")
    private <H> List<H> handlersOf(Class<H> handlerType) {
        // Only addHandler writes to this map, so every value is a list of the keyed handler type.
        return (List<H>) handlersByType.computeIfAbsent(handlerType, type -> new ArrayList<>());
    }

    private <H> void dispatch(Class<H> handlerType, Consumer<H> event) {
        for (H handler : handlersOf(handlerType)) {
            event.accept(handler);
        }
    }

    /** Forwards a cancellable event and reports whether any handler consumed it. */
    private <H> boolean dispatchCancellable(Class<H> handlerType, Predicate<H> event) {
        for (H handler : handlersOf(handlerType)) {
            if (event.test(handler)) {
                return true;
            }
        }
        return false;
    }

    @Override
    public void onLoadingStateChange(CefBrowser browser, boolean isLoading, boolean canGoBack, boolean canGoForward) {
        dispatch(CefLoadHandler.class,
                handler -> handler.onLoadingStateChange(browser, isLoading, canGoBack, canGoForward));
    }

    @Override
    public void onLoadStart(CefBrowser browser, CefFrame frame, CefRequest.TransitionType transitionType) {
        dispatch(CefLoadHandler.class, handler -> handler.onLoadStart(browser, frame, transitionType));
    }

    @Override
    public void onLoadEnd(CefBrowser browser, CefFrame frame, int httpStatusCode) {
        dispatch(CefLoadHandler.class, handler -> handler.onLoadEnd(browser, frame, httpStatusCode));
    }

    @Override
    public void onLoadError(CefBrowser browser, CefFrame frame, ErrorCode errorCode, String errorText, String failedUrl) {
        dispatch(CefLoadHandler.class,
                handler -> handler.onLoadError(browser, frame, errorCode, errorText, failedUrl));
    }

    @Override
    public void onBeforeContextMenu(CefBrowser browser, CefFrame frame, CefContextMenuParams params, CefMenuModel model) {
        dispatch(CefContextMenuHandler.class,
                handler -> handler.onBeforeContextMenu(browser, frame, params, model));
    }

    @Override
    public boolean onContextMenuCommand(CefBrowser browser, CefFrame frame, CefContextMenuParams params,
                                        int commandId, int eventFlags) {
        return dispatchCancellable(CefContextMenuHandler.class,
                handler -> handler.onContextMenuCommand(browser, frame, params, commandId, eventFlags));
    }

    @Override
    public void onContextMenuDismissed(CefBrowser browser, CefFrame frame) {
        dispatch(CefContextMenuHandler.class, handler -> handler.onContextMenuDismissed(browser, frame));
    }

    @Override
    public void onAddressChange(CefBrowser browser, CefFrame frame, String url) {
        dispatch(CefDisplayHandler.class, handler -> handler.onAddressChange(browser, frame, url));
    }

    @Override
    public void onTitleChange(CefBrowser browser, String title) {
        dispatch(CefDisplayHandler.class, handler -> handler.onTitleChange(browser, title));
    }

    @Override
    public boolean onTooltip(CefBrowser browser, String text) {
        return dispatchCancellable(CefDisplayHandler.class, handler -> handler.onTooltip(browser, text));
    }

    @Override
    public void onStatusMessage(CefBrowser browser, String value) {
        dispatch(CefDisplayHandler.class, handler -> handler.onStatusMessage(browser, value));
    }

    @Override
    public boolean onConsoleMessage(CefBrowser browser, CefSettings.LogSeverity level, String message,
                                    String source, int line) {
        return dispatchCancellable(CefDisplayHandler.class,
                handler -> handler.onConsoleMessage(browser, level, message, source, line));
    }

    @Override
    public boolean onCursorChange(CefBrowser browser, int cursorType) {
        return dispatchCancellable(CefDisplayHandler.class, handler -> handler.onCursorChange(browser, cursorType));
    }

    @Override
    public boolean getAudioParameters(CefBrowser browser, CefAudioParameters params) {
        return dispatchCancellable(CefAudioHandler.class, handler -> handler.getAudioParameters(browser, params));
    }

    @Override
    public void onAudioStreamStarted(CefBrowser browser, CefAudioParameters params, int channels) {
        dispatch(CefAudioHandler.class, handler -> handler.onAudioStreamStarted(browser, params, channels));
    }

    @Override
    public void onAudioStreamPacket(CefBrowser browser, DataPointer data, int frames, long pts) {
        dispatch(CefAudioHandler.class, handler -> handler.onAudioStreamPacket(browser, data, frames, pts));
    }

    @Override
    public void onAudioStreamStopped(CefBrowser browser) {
        dispatch(CefAudioHandler.class, handler -> handler.onAudioStreamStopped(browser));
    }

    @Override
    public void onAudioStreamError(CefBrowser browser, String text) {
        dispatch(CefAudioHandler.class, handler -> handler.onAudioStreamError(browser, text));
        MCEF.getLogger().warn("An audio stream threw an error: {}", text);
    }
}
