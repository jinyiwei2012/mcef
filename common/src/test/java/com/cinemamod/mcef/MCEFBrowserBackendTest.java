package com.cinemamod.mcef;

import org.cef.browser.CefBrowser;
import org.cef.callback.CefDragData;
import org.cef.event.CefKeyEvent;
import org.cef.event.CefMouseEvent;
import org.cef.event.CefMouseWheelEvent;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.lwjgl.glfw.GLFW.GLFW_KEY_0;
import static org.lwjgl.glfw.GLFW.GLFW_KEY_A;
import static org.lwjgl.glfw.GLFW.GLFW_KEY_EQUAL;
import static org.lwjgl.glfw.GLFW.GLFW_KEY_LEFT;
import static org.lwjgl.glfw.GLFW.GLFW_KEY_MINUS;
import static org.lwjgl.glfw.GLFW.GLFW_KEY_R;
import static org.lwjgl.glfw.GLFW.GLFW_KEY_RIGHT;
import static org.lwjgl.glfw.GLFW.GLFW_MOD_ALT;
import static org.lwjgl.glfw.GLFW.GLFW_MOD_CONTROL;

class MCEFBrowserBackendTest {
    @Test
    void shortcutsDriveTheBackendWithoutForwardingKeyEvents() {
        FakeBackend backend = new FakeBackend();
        TestBrowser browser = new TestBrowser(backend);
        backend.canGoBack = true;
        backend.canGoForward = true;

        browser.sendKeyPress(GLFW_KEY_R, 0, GLFW_MOD_CONTROL);
        browser.sendKeyPress(GLFW_KEY_LEFT, 0, GLFW_MOD_ALT);
        browser.sendKeyPress(GLFW_KEY_RIGHT, 0, GLFW_MOD_ALT);
        browser.sendKeyRelease(GLFW_KEY_R, 0, GLFW_MOD_CONTROL);
        browser.sendKeyTyped('r', GLFW_MOD_CONTROL);

        assertEquals(1, backend.reloads);
        assertEquals(1, backend.backs);
        assertEquals(1, backend.forwards);
        assertTrue(backend.keyEvents.isEmpty());

        browser.sendKeyPress(GLFW_KEY_A, 0, 0);
        assertEquals(1, backend.keyEvents.size());
    }

    @Test
    void failedNavigationShortcutFallsThroughToKeyEvent() {
        FakeBackend backend = new FakeBackend();
        TestBrowser browser = new TestBrowser(backend);

        browser.sendKeyPress(GLFW_KEY_LEFT, 0, GLFW_MOD_ALT);

        assertEquals(0, backend.backs);
        assertEquals(1, backend.keyEvents.size());
    }

    @Test
    void zoomShortcutsAndWheelClampThroughTheBackend() {
        FakeBackend backend = new FakeBackend();
        TestBrowser browser = new TestBrowser(backend);

        backend.zoom = 8.5;
        browser.sendKeyPress(GLFW_KEY_EQUAL, 0, GLFW_MOD_CONTROL);
        assertEquals(9.0, backend.zoom);
        int zoomCallsAfterClamp = backend.zoomSets.size();
        browser.sendKeyPress(GLFW_KEY_EQUAL, 0, GLFW_MOD_CONTROL);
        assertEquals(9.0, backend.zoom);
        assertEquals(zoomCallsAfterClamp, backend.zoomSets.size());

        backend.zoom = -9.0;
        browser.sendKeyPress(GLFW_KEY_MINUS, 0, GLFW_MOD_CONTROL);
        assertEquals(-9.0, backend.zoom);

        browser.sendMouseWheel(1, 2, 0.0, GLFW_MOD_CONTROL);
        assertTrue(backend.wheelEvents.isEmpty());
        browser.sendMouseWheel(1, 2, 1.2, 0);
        assertEquals(1, backend.wheelEvents.size());

        backend.zoom = 4.0;
        browser.sendKeyPress(GLFW_KEY_0, 0, GLFW_MOD_CONTROL);
        assertEquals(0.0, backend.zoom);
    }

    @Test
    void mouseInputIsForwardedThroughTheBackend() {
        FakeBackend backend = new FakeBackend();
        TestBrowser browser = new TestBrowser(backend);

        browser.sendMouseMove(10, 20);
        browser.sendMousePress(10, 20, 1);
        browser.sendMouseRelease(10, 20, 1);

        assertEquals(3, backend.mouseEvents.size());
    }

    private static final class TestBrowser extends MCEFBrowser {
        TestBrowser(FakeBackend backend) {
            super(null, "about:blank", false, task -> { }, browser -> backend);
        }

        @Override
        public boolean startDragging(CefBrowser browser, CefDragData data, int mask, int x, int y) {
            return false;
        }
    }

    private static final class FakeBackend implements MCEFBrowserBackend {
        int reloads;
        int backs;
        int forwards;
        boolean canGoBack;
        boolean canGoForward;
        double zoom;
        final List<Double> zoomSets = new ArrayList<>();
        final List<CefKeyEvent> keyEvents = new ArrayList<>();
        final List<CefMouseEvent> mouseEvents = new ArrayList<>();
        final List<CefMouseWheelEvent> wheelEvents = new ArrayList<>();

        @Override
        public void reload() {
            reloads++;
        }

        @Override
        public boolean canGoBack() {
            return canGoBack;
        }

        @Override
        public void goBack() {
            backs++;
        }

        @Override
        public boolean canGoForward() {
            return canGoForward;
        }

        @Override
        public void goForward() {
            forwards++;
        }

        @Override
        public double getZoomLevel() {
            return zoom;
        }

        @Override
        public void setZoomLevel(double zoomLevel) {
            zoom = zoomLevel;
            zoomSets.add(zoomLevel);
        }

        @Override
        public void sendKeyEvent(CefKeyEvent event) {
            keyEvents.add(event);
        }

        @Override
        public void sendMouseEvent(CefMouseEvent event) {
            mouseEvents.add(event);
        }

        @Override
        public void sendMouseWheelEvent(CefMouseWheelEvent event) {
            wheelEvents.add(event);
        }
    }
}
