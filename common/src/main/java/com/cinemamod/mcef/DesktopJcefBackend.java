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

import org.cef.event.CefKeyEvent;
import org.cef.event.CefMouseEvent;
import org.cef.event.CefMouseWheelEvent;

/** Desktop adapter that forwards browser commands to the inherited JCEF OSR implementation. */
final class DesktopJcefBackend implements MCEFBrowserBackend {
    private final MCEFBrowser browser;

    DesktopJcefBackend(MCEFBrowser browser) {
        this.browser = browser;
    }

    @Override
    public void reload() {
        browser.reload();
    }

    @Override
    public boolean canGoBack() {
        return browser.canGoBack();
    }

    @Override
    public void goBack() {
        browser.goBack();
    }

    @Override
    public boolean canGoForward() {
        return browser.canGoForward();
    }

    @Override
    public void goForward() {
        browser.goForward();
    }

    @Override
    public double getZoomLevel() {
        return browser.getZoomLevel();
    }

    @Override
    public void setZoomLevel(double zoomLevel) {
        browser.setZoomLevel(zoomLevel);
    }

    @Override
    public void sendKeyEvent(CefKeyEvent event) {
        browser.dispatchKeyEvent(event);
    }

    @Override
    public void sendMouseEvent(CefMouseEvent event) {
        browser.dispatchMouseEvent(event);
    }

    @Override
    public void sendMouseWheelEvent(CefMouseWheelEvent event) {
        browser.dispatchMouseWheelEvent(event);
    }
}
