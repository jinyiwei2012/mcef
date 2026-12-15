package com.cinemamod.mcef;

import org.cef.browser.CefBrowser;
import org.cef.callback.CefDragData;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

class MCEFBrowserDragDispatchTest {
    @Test
    void helperDispatchesOnceToTheCefHandlerOverload() {
        CapturingBrowser browser = new CapturingBrowser();

        // No native drag object is constructed. This test covers overload dispatch and argument
        // forwarding, not the CEF drag engine itself.
        browser.startDragging(null, 0x15, 11, -13);

        assertEquals(1, browser.calls);
        assertSame(browser, browser.receivedBrowser);
        assertNull(browser.receivedData);
        assertEquals(0x15, browser.receivedMask);
        assertEquals(11, browser.receivedX);
        assertEquals(-13, browser.receivedY);
    }

    @Test
    void constructionSchedulesRendererInitializationWithoutRunningGl() {
        CapturingBrowser browser = new CapturingBrowser();
        assertEquals(1, browser.scheduled.size());
        assertNotNull(browser.getRenderer());
        assertNotNull(browser.scheduled.get(0));
    }

    private static final class CapturingBrowser extends MCEFBrowser {
        private final java.util.List<Runnable> scheduled;
        private int calls;
        private CefBrowser receivedBrowser;
        private CefDragData receivedData;
        private int receivedMask;
        private int receivedX;
        private int receivedY;

        CapturingBrowser() {
            this(new java.util.ArrayList<>());
        }

        private CapturingBrowser(java.util.List<Runnable> scheduled) {
            super(null, "about:blank", false, scheduled::add);
            this.scheduled = scheduled;
        }

        @Override
        public boolean startDragging(CefBrowser browser, CefDragData data, int mask, int x, int y) {
            calls++;
            receivedBrowser = browser;
            receivedData = data;
            receivedMask = mask;
            receivedX = x;
            receivedY = y;
            return false;
        }

        @Override
        protected void finalize() {
            // This fixture neither creates a native browser nor runs GL initialization. Do not
            // enter MCEFBrowser/CefBrowser_N finalizers, which require Minecraft/native CEF.
        }
    }
}
