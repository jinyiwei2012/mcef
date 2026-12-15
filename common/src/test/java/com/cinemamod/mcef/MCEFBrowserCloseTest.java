package com.cinemamod.mcef;

import org.cef.browser.CefBrowser;
import org.cef.callback.CefDragData;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MCEFBrowserCloseTest {
    @Test
    void closeRunsCleanupOnceAcrossBothOverloads() {
        TestBrowser browser = new TestBrowser();
        List<Integer> cursors = new ArrayList<>();
        browser.setCursorChangeListener(cursors::add);

        browser.close(true);
        browser.close(true);
        browser.close();

        assertEquals(List.of(0), cursors);
    }

    @Test
    void browserNoLongerReliesOnAGcFinalizerForCleanup() {
        assertTrue(Arrays.stream(MCEFBrowser.class.getDeclaredMethods())
                .noneMatch(method -> method.getName().equals("finalize")));
    }

    private static final class TestBrowser extends MCEFBrowser {
        TestBrowser() {
            super(null, "about:blank", false, task -> { });
        }

        @Override
        public boolean startDragging(CefBrowser browser, CefDragData data, int mask, int x, int y) {
            return false;
        }
    }
}
