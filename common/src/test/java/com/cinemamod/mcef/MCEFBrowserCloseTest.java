package com.cinemamod.mcef;

import org.cef.browser.CefBrowser;
import org.cef.callback.CefDragData;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MCEFBrowserCloseTest {
    @Test
    void forcedCloseCleansUpOnceAndOnBeforeCloseDoesNotRepeat() {
        TestBrowser browser = new TestBrowser();
        List<Integer> cursors = new ArrayList<>();
        browser.setCursorChangeListener(cursors::add);

        browser.close(true);
        browser.close(true);
        browser.close();
        browser.onBeforeClose();

        assertEquals(List.of(0), cursors);
    }

    @Test
    void nonForcedCloseDefersCleanupUntilTheBrowserActuallyCloses() {
        TestBrowser browser = new TestBrowser();
        List<Integer> cursors = new ArrayList<>();
        browser.setCursorChangeListener(cursors::add);

        browser.close(false);

        assertTrue(cursors.isEmpty(), "a cancelled non-forced close must keep the live browser painting");
        browser.onBeforeClose();
        assertEquals(List.of(0), cursors);
    }

    @Test
    void cursorListenerFailureDoesNotEscapeClose() {
        TestBrowser browser = new TestBrowser();
        AtomicBoolean attempted = new AtomicBoolean(false);
        browser.setCursorChangeListener(id -> {
            attempted.set(true);
            throw new IllegalStateException("listener boom");
        });

        assertDoesNotThrow(() -> browser.close(true));
        assertTrue(attempted.get());
    }

    @Test
    void closedBrowserDoesNotInitializeRendererAfterClose() {
        TestBrowser browser = new TestBrowser();
        browser.setCursorChangeListener(id -> { });
        browser.close(true);

        assertDoesNotThrow(() -> {
            for (Runnable task : browser.scheduled) {
                task.run();
            }
        });
        assertEquals(0, browser.getRenderer().getTextureID());
    }

    @Test
    void browserDoesNotDeclareItsOwnGcFinalizer() {
        assertTrue(Arrays.stream(MCEFBrowser.class.getDeclaredMethods())
                .noneMatch(method -> method.getName().equals("finalize")));
    }

    private static final class TestBrowser extends MCEFBrowser {
        private final List<Runnable> scheduled;

        TestBrowser() {
            this(new ArrayList<>());
        }

        private TestBrowser(List<Runnable> scheduled) {
            super(null, "about:blank", false, scheduled::add);
            this.scheduled = scheduled;
        }

        @Override
        public boolean startDragging(CefBrowser browser, CefDragData data, int mask, int x, int y) {
            return false;
        }
    }
}
