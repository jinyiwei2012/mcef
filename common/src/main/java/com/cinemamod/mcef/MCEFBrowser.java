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

import com.cinemamod.mcef.listeners.MCEFCursorChangeListener;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Minecraft;
import org.cef.CefClient;
import org.cef.browser.CefBrowser;
import org.cef.browser.CefBrowserOsr;
import org.cef.callback.CefDragData;
import org.cef.event.CefKeyEvent;
import org.cef.event.CefMouseEvent;
import org.cef.event.CefMouseWheelEvent;
import org.cef.misc.CefCursorType;
import org.lwjgl.glfw.GLFW;

import java.awt.*;
import java.nio.ByteBuffer;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;

import static org.lwjgl.glfw.GLFW.*;
import static org.lwjgl.opengl.GL11.*;

/**
 * An instance of an "Off-screen rendered" Chromium web browser.
 * Complete with a renderer, keyboard and mouse inputs, optional
 * browser control shortcuts, cursor handling, drag & drop support.
 */
public class MCEFBrowser extends CefBrowserOsr {
    /** Chromium accepts a zoom level in the range [-MAX_ZOOM_LEVEL, MAX_ZOOM_LEVEL]. */
    private static final double MAX_ZOOM_LEVEL = 9;
    private static final double ZOOM_STEP = 1;
    /**
     * Standard GLFW cursors are cached per type for the process lifetime (one bounded handle per
     * CEF cursor type); they are created on the caller's thread, which must own the GLFW state.
     */
    private static final ConcurrentHashMap<CefCursorType, Long> GLFW_CURSORS = new ConcurrentHashMap<>();

    /**
     * The renderer for the browser.
     */
    private final MCEFRenderer renderer;
    private final MCEFDesktopFrameConsumer frameConsumer;
    private final MCEFBrowserBackend backend;
    /**
     * Stores information about drag & drop.
     */
    private final MCEFDragContext dragContext = new MCEFDragContext();
    /**
     * A listener that defines that happens when a cursor changes in the browser.
     * E.g. when you've hovered over a button, an input box, are selecting text, etc...
     * A default listener is created in the constructor that sets the cursor type to
     * the appropriate cursor based on the event.
     */
    private MCEFCursorChangeListener cursorChangeListener;
    /**
     * Whether MCEF should mimic the controls of a typical web browser.
     * E.g. CTRL+R for reload, CTRL+Left for back, CTRL+Right for forward, etc...
     */
    private boolean browserControls = true;
    private final boolean macOSPlatform = MCEFPlatform.getPlatform().isMacOS();
    /**
     * Used to track when a full repaint should occur.
     */
    private int lastWidth = 0, lastHeight = 0;
    /**
     * A bitset representing what mouse buttons are currently pressed.
     * CEF is a bit odd and implements mouse buttons as a part of modifier flags.
     */
    private int btnMask = 0;

    // Data relating to popups and graphics
    // Marked as protected in-case a mod wants to extend MCEFBrowser and override the repaint logic
    protected ByteBuffer popupGraphics;
    protected Rectangle popupSize;
    protected boolean showPopup = false;
    protected boolean popupDrawn = false;
    private final AtomicBoolean closed = new AtomicBoolean(false);

    public MCEFBrowser(MCEFClient client, String url, boolean transparent) {
        this(client.getHandle(), url, transparent,
                task -> Minecraft.getInstance().submit(task), DesktopJcefBackend::new);
    }

    // Keep renderer scheduling and backend injectable without changing the mod-facing constructor.
    MCEFBrowser(CefClient client, String url, boolean transparent, Consumer<Runnable> renderScheduler) {
        this(client, url, transparent, renderScheduler, DesktopJcefBackend::new);
    }

    MCEFBrowser(CefClient client, String url, boolean transparent, Consumer<Runnable> renderScheduler,
                Function<MCEFBrowser, MCEFBrowserBackend> backendFactory) {
        super(client, url, transparent, null);
        renderer = new MCEFRenderer(transparent);
        frameConsumer = new MCEFDesktopFrameConsumer(renderer);
        backend = backendFactory.apply(this);
        cursorChangeListener = (cefCursorID) -> setCursor(CefCursorType.fromId(cefCursorID));
        renderScheduler.accept(this::initializeRenderer);
    }

    private void initializeRenderer() {
        if (!closed.get()) {
            renderer.initialize();
        }
    }

    public MCEFRenderer getRenderer() {
        return renderer;
    }

    public MCEFCursorChangeListener getCursorChangeListener() {
        return cursorChangeListener;
    }

    public void setCursorChangeListener(MCEFCursorChangeListener cursorChangeListener) {
        this.cursorChangeListener = cursorChangeListener;
    }

    public boolean usingBrowserControls() {
        return browserControls;
    }

    /**
     * Enabling browser controls tells MCEF to mimic the behavior of an actual browser.
     * CTRL+R for reload, CTRL+Left for back, CTRL+Right for forward, etc...
     *
     * @param browserControls whether browser controls should be enabled
     * @return the browser instance
     */
    public MCEFBrowser useBrowserControls(boolean browserControls) {
        this.browserControls = browserControls;
        return this;
    }

    public MCEFDragContext getDragContext() {
        return dragContext;
    }

    @Override
    public void loadURL(String url) {
        backend.loadURL(url);
    }

    @Override
    public String getURL() {
        return backend.getURL();
    }

    @Override
    public void executeJavaScript(String code, String url, int line) {
        backend.executeJavaScript(code, url, line);
    }

    @Override
    public boolean isLoading() {
        return backend.isLoading();
    }

    @Override
    public void stopLoad() {
        backend.stopLoad();
    }

    @Override
    public void setFocus(boolean enable) {
        backend.setFocus(enable);
    }

    // Popups
    @Override
    public void onPopupShow(CefBrowser browser, boolean show) {
        if (closed.get()) {
            return;
        }
        super.onPopupShow(browser, show);
        showPopup = show;
        if (!show) popupDrawn = false;
    }

    @Override
    public void onPopupSize(CefBrowser browser, Rectangle size) {
        if (closed.get()) {
            return;
        }
        super.onPopupSize(browser, size);
        ByteBuffer allocated = MCEFPopupBuffer.allocate(size);
        if (allocated == null) {
            popupGraphics = null;
            popupSize = null;
            MCEF.getLogger().warn("Ignoring invalid java-cef popup size: {}", size);
        } else {
            popupGraphics = allocated;
            popupSize = size;
        }
    }

    // Graphics
    @Override
    public void onPaint(CefBrowser browser, boolean popup, Rectangle[] dirtyRects, ByteBuffer buffer, int width, int height) {
        // nothing to update
        if (closed.get() || dirtyRects.length == 0)
            return;

        if (popup) {
            paintPopup(dirtyRects, buffer);
        } else {
            paintView(dirtyRects, buffer, width, height);
        }
    }

    /**
     * Uploads a view paint to the renderer texture.
     * <p>
     * Popup pixels live in the same texture, so a view paint also has to put them back on top of the
     * freshly uploaded regions (or restore the view pixels they used to cover).
     */
    private void paintView(Rectangle[] dirtyRects, ByteBuffer buffer, int width, int height) {
        if (lastWidth != width || lastHeight != height) {
            lastWidth = width;
            lastHeight = height;
            // Upload the full texture through the render-thread frame seam; this also sets up the
            // texture size and creates the texture.
            frameConsumer.submit(new MCEFRawFrameSnapshot(buffer, width, height,
                    new Rectangle[]{new Rectangle(0, 0, width, height)}));
            return;
        }

        if (renderer.getTextureID() == 0) return;
        RenderSystem.bindTexture(renderer.getTextureID());
        try {
            for (Rectangle dirtyRect : dirtyRects) {
                MCEFDesktopFrameConsumer.selectUnpackRegion(width, dirtyRect.x, dirtyRect.y);
                renderer.onPaint(buffer, dirtyRect.x, dirtyRect.y, dirtyRect.width, dirtyRect.height);
            }
            paintPopupArea(buffer, width);
        } finally {
            MCEFDesktopFrameConsumer.resetUnpackRegion();
        }
    }

    /**
     * Blits the cached popup pixels over the view texture, or restores the view pixels the popup used
     * to cover once it has been closed.
     */
    private void paintPopupArea(ByteBuffer viewBuffer, int viewWidth) {
        if (popupSize == null) {
            return;
        }
        if (!showPopup) {
            // The popup is gone. Nothing had to be cached: the view buffer still holds whatever the
            // popup was covering, so that region can be painted straight from it.
            MCEFDesktopFrameConsumer.selectUnpackRegion(viewWidth, popupSize.x, popupSize.y);
            renderer.onPaint(viewBuffer, popupSize.x, popupSize.y, popupSize.width, popupSize.height);
            popupGraphics = null;
            popupSize = null;
        } else if (popupDrawn && popupGraphics != null) {
            // Chromium does not keep this data in memory outside of the paint loop, so it has to be
            // copied around, which wastes performance
            MCEFDesktopFrameConsumer.selectUnpackRegion(popupSize.width, 0, 0);
            renderer.onPaint(popupGraphics, popupSize.x, popupSize.y, popupSize.width, popupSize.height);
        }
    }

    /** Uploads a popup paint and keeps a copy of its pixels for the following view paints. */
    private void paintPopup(Rectangle[] dirtyRects, ByteBuffer buffer) {
        if (renderer.getTextureID() == 0) return;
        // A popup paint can arrive before onPopupSize(), and then there is nowhere to blit it.
        if (popupSize == null) return;

        RenderSystem.bindTexture(renderer.getTextureID());
        try {
            for (Rectangle dirtyRect : dirtyRects) {
                MCEFDesktopFrameConsumer.selectUnpackRegion(popupSize.width, dirtyRect.x, dirtyRect.y);
                renderer.onPaint(buffer, popupSize.x + dirtyRect.x, popupSize.y + dirtyRect.y,
                        dirtyRect.width, dirtyRect.height);
            }
        } finally {
            MCEFDesktopFrameConsumer.resetUnpackRegion();
        }

        MCEFPopupBuffer.copyDirtyRects(buffer, popupGraphics, popupSize.width, dirtyRects);
        popupDrawn = true;
    }

    public void resize(int width, int height) {
        browser_rect_.setBounds(0, 0, width, height);
        wasResized(width, height);
        frameConsumer.resize(width, height);
    }

    // Inputs

    /** Returns {@code true} when the key carries a browser-control shortcut (without performing it). */
    private boolean isBrowserControlKey(int keyCode, int modifiers) {
        return browserControls && MCEFShortcuts.isShortcut(keyCode, modifiers);
    }

    /**
     * Applies the browser-control shortcut bound to the given key, if any.
     *
     * @return {@code true} when a shortcut consumed the key, meaning the key must not be forwarded to CEF
     */
    private boolean handleBrowserControlKey(int keyCode, int modifiers) {
        if (!browserControls) {
            return false;
        }
        MCEFShortcuts.Action action = MCEFShortcuts.actionFor(keyCode, modifiers);
        return action != null && applyShortcut(action);
    }

    private boolean applyShortcut(MCEFShortcuts.Action action) {
        return switch (action) {
            case RELOAD -> applyAction(backend::reload);
            case ZOOM_IN -> applyAction(() -> changeZoom(ZOOM_STEP));
            case ZOOM_OUT -> applyAction(() -> changeZoom(-ZOOM_STEP));
            case ZOOM_RESET -> applyAction(() -> backend.setZoomLevel(0));
            case BACK -> applyNavigation(backend::canGoBack, backend::goBack);
            case FORWARD -> applyNavigation(backend::canGoForward, backend::goForward);
        };
    }

    private static boolean applyAction(Runnable action) {
        action.run();
        return true;
    }

    private static boolean applyNavigation(BooleanSupplier canNavigate, Runnable navigate) {
        if (!canNavigate.getAsBoolean()) {
            return false;
        }
        navigate.run();
        return true;
    }

    private void changeZoom(double delta) {
        double zoom = backend.getZoomLevel();
        double target = Math.max(-MAX_ZOOM_LEVEL, Math.min(MAX_ZOOM_LEVEL, zoom + delta));
        if (target != zoom) {
            backend.setZoomLevel(target);
        }
    }

    public void sendKeyPress(int keyCode, long scanCode, int modifiers) {
        if (handleBrowserControlKey(keyCode, modifiers)) {
            return;
        }

        CefKeyEvent e = new CefKeyEvent(CefKeyEvent.KEY_PRESS, keyCode, (char) keyCode, modifiers);
        e.scancode = scanCode;
        backend.sendKeyEvent(e);
    }

    public void sendKeyRelease(int keyCode, long scanCode, int modifiers) {
        // Shortcuts fire on press only; swallowing their release keeps CEF from seeing a lone key-up.
        if (isBrowserControlKey(keyCode, modifiers)) {
            return;
        }

        CefKeyEvent e = new CefKeyEvent(CefKeyEvent.KEY_RELEASE, keyCode, (char) keyCode, modifiers);
        e.scancode = scanCode;
        backend.sendKeyEvent(e);
    }

    public void sendKeyTyped(char c, int modifiers) {
        // Typed characters mirror the shortcut keys; the press already performed the action.
        if (browserControls && MCEFShortcuts.isTypedShortcut(c, modifiers)) {
            return;
        }

        CefKeyEvent e = new CefKeyEvent(CefKeyEvent.KEY_TYPE, c, c, modifiers);
        backend.sendKeyEvent(e);
    }

    public void sendMouseMove(int mouseX, int mouseY) {
        CefMouseEvent e = new CefMouseEvent(CefMouseEvent.MOUSE_MOVED, mouseX, mouseY, 0, 0, dragContext.getVirtualModifiers(btnMask));
        backend.sendMouseEvent(e);

        if (dragContext.isDragging())
            this.dragTargetDragOver(new Point(mouseX, mouseY), 0, dragContext.getMask());
    }

    public void sendMousePress(int mouseX, int mouseY, int button) {
        int cefButton = MCEFMouseInput.cefButton(button);
        btnMask = MCEFMouseInput.press(btnMask, cefButton);

        CefMouseEvent e = new CefMouseEvent(GLFW_PRESS, mouseX, mouseY, 1, cefButton, btnMask);
        backend.sendMouseEvent(e);
    }

    public void sendMouseRelease(int mouseX, int mouseY, int button) {
        int cefButton = MCEFMouseInput.cefButton(button);
        btnMask = MCEFMouseInput.release(btnMask, cefButton);

        CefMouseEvent e = new CefMouseEvent(GLFW_RELEASE, mouseX, mouseY, 1, cefButton, btnMask);
        backend.sendMouseEvent(e);

        // drag&drop
        if (dragContext.isDragging() && button == 0) {
            finishDragging(mouseX, mouseY);
        }
    }

    public void sendMouseWheel(int mouseX, int mouseY, double amount, int modifiers) {
        if (browserControls && (modifiers & GLFW_MOD_CONTROL) != 0) {
            if (amount > 0) {
                changeZoom(ZOOM_STEP);
            } else if (amount < 0) {
                changeZoom(-ZOOM_STEP);
            }
            return;
        }

        amount = MCEFMouseInput.adjustWheelAmount(amount, macOSPlatform);
        CefMouseWheelEvent e = new CefMouseWheelEvent(CefMouseWheelEvent.WHEEL_UNIT_SCROLL, mouseX, mouseY, amount, modifiers);
        backend.sendMouseWheelEvent(e);
    }

    // Drag & drop
    @Override
    public boolean startDragging(CefBrowser browser, CefDragData dragData, int mask, int x, int y) {
        dragContext.startDragging(dragData, mask);
        this.dragTargetDragEnter(dragContext.getDragData(), new Point(x, y), btnMask, dragContext.getMask());
        // Indicates to CEF to not handle the drag event natively
        // reason: native drag handling doesn't work with off screen rendering
        return false;
    }

    @Override
    public void updateDragCursor(CefBrowser browser, int operation) {
        if (dragContext.updateCursor(operation))
            // If the cursor to display for the drag event changes, then update the cursor
            this.onCursorChange(this, dragContext.updateAndGetVirtualCursor(dragContext.getActualCursor()));

        super.updateDragCursor(browser, operation);
    }

    // Expose drag & drop functions
    public void startDragging(CefDragData dragData, int mask, int x, int y) {
        startDragging(this, dragData, mask, x, y);
    }

    public void finishDragging(int x, int y) {
        dragTargetDrop(new Point(x, y), btnMask);
        dragTargetDragLeave();
        dragContext.stopDragging();
        this.onCursorChange(this, dragContext.getActualCursor());
    }

    public void cancelDrag() {
        dragTargetDragLeave();
        dragContext.stopDragging();
        this.onCursorChange(this, dragContext.getActualCursor());
    }

    // Closing
    @Override
    public void close(boolean forceClose) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft == null || minecraft.isSameThread()) {
            closeOnClientThread(forceClose);
        } else {
            minecraft.execute(() -> closeOnClientThread(forceClose));
        }
    }

    private void closeOnClientThread(boolean forceClose) {
        if (forceClose) {
            cleanupResources();
        }
        super.close(forceClose);
    }

    public void close() {
        close(true);
    }

    @Override
    public void onBeforeClose() {
        cleanupResources();
        super.onBeforeClose();
    }

    private void cleanupResources() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft == null || minecraft.isSameThread()) {
            releaseGraphics();
        } else {
            minecraft.execute(this::releaseGraphics);
        }
    }

    private void releaseGraphics() {
        popupGraphics = null;
        popupSize = null;
        showPopup = false;
        popupDrawn = false;
        try {
            frameConsumer.close();
        } catch (RuntimeException | LinkageError error) {
            MCEF.getLogger().error("Could not clean up browser renderer", error);
        }
        MCEFCursorChangeListener listener = cursorChangeListener;
        if (listener != null) {
            try {
                listener.onCursorChange(0);
            } catch (RuntimeException | LinkageError error) {
                MCEF.getLogger().error("Browser cursor change listener failed during close", error);
            }
        }
    }

    // Cursor handling
    @Override
    public boolean onCursorChange(CefBrowser browser, int cursorType) {
        cursorType = dragContext.updateAndGetVirtualCursor(cursorType);
        MCEFCursorChangeListener listener = cursorChangeListener;
        if (listener != null) {
            listener.onCursorChange(cursorType);
        }
        return backend.onCursorChange(browser, cursorType);
    }

    public void setCursor(CefCursorType cursorType) {
        if (cursorType == CefCursorType.NONE) {
            GLFW.glfwSetInputMode(Minecraft.getInstance().getWindow().getWindow(), GLFW_CURSOR, GLFW_CURSOR_HIDDEN);
        } else {
            GLFW.glfwSetInputMode(Minecraft.getInstance().getWindow().getWindow(), GLFW_CURSOR, GLFW_CURSOR_NORMAL);
            GLFW.glfwSetCursor(Minecraft.getInstance().getWindow().getWindow(), getGLFWCursorHandle(cursorType));
        }
    }

    private static long getGLFWCursorHandle(CefCursorType cursorType) {
        return GLFW_CURSORS.computeIfAbsent(cursorType, type -> GLFW.glfwCreateStandardCursor(type.glfwId));
    }

    // Package-private bridges for DesktopJcefBackend; the inherited JCEF methods would otherwise
    // dispatch back through this class's overrides.
    void dispatchKeyEvent(CefKeyEvent event) {
        sendKeyEvent(event);
    }

    void dispatchMouseEvent(CefMouseEvent event) {
        sendMouseEvent(event);
    }

    void dispatchMouseWheelEvent(CefMouseWheelEvent event) {
        sendMouseWheelEvent(event);
    }

    void bridgeLoadURL(String url) {
        super.loadURL(url);
    }

    String bridgeGetURL() {
        return super.getURL();
    }

    void bridgeExecuteJavaScript(String code, String url, int line) {
        super.executeJavaScript(code, url, line);
    }

    boolean bridgeIsLoading() {
        return super.isLoading();
    }

    void bridgeStopLoad() {
        super.stopLoad();
    }

    void bridgeSetFocus(boolean enable) {
        super.setFocus(enable);
    }

    boolean bridgeOnCursorChange(CefBrowser browser, int cursorType) {
        return super.onCursorChange(browser, cursorType);
    }
}
