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

import org.cef.browser.CefBrowser;
import org.cef.event.CefKeyEvent;
import org.cef.event.CefMouseEvent;
import org.cef.event.CefMouseWheelEvent;

/**
 * Command surface MCEFBrowser uses to drive the underlying browser implementation. The desktop
 * adapter delegates to the inherited JCEF {@code CefBrowserOsr} methods; an Android variant can
 * provide its own implementation behind the same MCEFBrowser public API.
 */
interface MCEFBrowserBackend {
    // Navigation and scripts
    void loadURL(String url);

    String getURL();

    void executeJavaScript(String code, String url, int line);

    boolean isLoading();

    void stopLoad();

    void reload();

    boolean canGoBack();

    void goBack();

    boolean canGoForward();

    void goForward();

    double getZoomLevel();

    void setZoomLevel(double zoomLevel);

    void setFocus(boolean enable);

    // Input events
    void sendKeyEvent(CefKeyEvent event);

    void sendMouseEvent(CefMouseEvent event);

    void sendMouseWheelEvent(CefMouseWheelEvent event);

    // Cursor callback forwarding
    boolean onCursorChange(CefBrowser browser, int cursorType);
}
