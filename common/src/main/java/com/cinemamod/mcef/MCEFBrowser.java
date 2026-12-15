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
import com.mojang.blaze3d.platform.GlStateManager;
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
import org.lwjgl.system.MemoryUtil;

import java.awt.*;
import java.nio.ByteBuffer;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

import static org.lwjgl.glfw.GLFW.*;
import static org.lwjgl.opengl.GL11.*;

/**
 * An instance of an "Off-screen rendered" Chromium web browser.
 * Complete with a renderer, keyboard and mouse inputs, optional
 * browser control shortcuts, cursor handling, drag & drop support.
 */
public class MCEFBrowser extends CefBrowserOsr {
    /** Chromium accepts a zoom level in the range [-MIN_ZOOM_LEVEL, MAX_ZOOM_LEVEL]. */
    private static final int MAX_ZOOM_LEVEL = 9;
    private static final long ZOOM_STEP = 1;

    /**
     * Number of lines scrolled per mouse-wheel notch on platforms without smooth-scroll support.
     */
    private static final double WHEEL_SCROLL_MULTIPLIER = 3;
    /**
     * The renderer for the browser.
     */
    private final MCEFRenderer renderer;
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
        this(client.getHandle(), url, transparent, task -> Minecraft.getInstance().submit(task));
    }

    // Keep renderer scheduling injectable without changing the mod-facing constructor.
    MCEFBrowser(CefClient client, String url, boolean transparent, Consumer<Runnable> renderScheduler) {
        super(client, url, transparent, null);
        renderer = new MCEFRenderer(transparent);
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

    // Popups
    @Override
    public void onPopupShow(CefBrowser browser, boolean show) {
        super.onPopupShow(browser, show);
        showPopup = show;
        if (!show) popupDrawn = false;
    }

    @Override
    public void onPopupSize(CefBrowser browser, Rectangle size) {
        super.onPopupSize(browser, size);
        popupSize = size;
        this.popupGraphics = ByteBuffer.allocateDirect(
                size.width * size.height * 4
        );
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
            // upload full texture
            // this also sets up the texture size and creates the texture
            try {
                renderer.onPaint(buffer, width, height);
            } finally {
                resetUnpackRegion();
            }
            return;
        }

        if (renderer.getTextureID() == 0) return;
        RenderSystem.bindTexture(renderer.getTextureID());
        try {
            for (Rectangle dirtyRect : dirtyRects) {
                selectUnpackRegion(width, dirtyRect.x, dirtyRect.y);
                renderer.onPaint(buffer, dirtyRect.x, dirtyRect.y, dirtyRect.width, dirtyRect.height);
            }
            paintPopupArea(buffer, width);
        } finally {
            resetUnpackRegion();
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
            selectUnpackRegion(viewWidth, popupSize.x, popupSize.y);
            renderer.onPaint(viewBuffer, popupSize.x, popupSize.y, popupSize.width, popupSize.height);
            popupGraphics = null;
            popupSize = null;
        } else if (popupDrawn && popupGraphics != null) {
            // Chromium does not keep this data in memory outside of the paint loop, so it has to be
            // copied around, which wastes performance
            selectUnpackRegion(popupSize.width, 0, 0);
            renderer.onPaint(popupGraphics, popupSize.x, popupSize.y, popupSize.width, popupSize.height);
        }
    }

    /** Uploads a popup paint and keeps a copy of its pixels for the following view paints. */
    private void paintPopup(Rectangle[] dirtyRects, ByteBuffer buffer) {
        if (renderer.getTextureID() == 0) return;
        // A popup paint can arrive before onPopupSize(), and then there is nowhere to blit it.
        if (popupSize == null) return;

        RenderSystem.bindTexture(renderer.getTextureID());
        int copyStart = buffer.capacity();
        int copyEnd = 0;
        try {
            for (Rectangle dirtyRect : dirtyRects) {
                selectUnpackRegion(popupSize.width, dirtyRect.x, dirtyRect.y);
                renderer.onPaint(buffer, popupSize.x + dirtyRect.x, popupSize.y + dirtyRect.y,
                        dirtyRect.width, dirtyRect.height);

                int regionStart = bufferOffset(dirtyRect.x, dirtyRect.y, popupSize.width);
                if (regionStart < copyStart) copyStart = regionStart;

                int regionEnd = bufferOffset(dirtyRect.x + dirtyRect.width, dirtyRect.y + dirtyRect.height,
                        popupSize.width);
                if (regionEnd > copyEnd) copyEnd = regionEnd;
            }
        } finally {
            resetUnpackRegion();
        }

        copyPopupPixels(buffer, copyStart, copyEnd);
        popupDrawn = true;
    }

    /** Copies the freshly painted popup pixels out of the CEF paint buffer into {@link #popupGraphics}. */
    private void copyPopupPixels(ByteBuffer buffer, int regionStart, int regionEnd) {
        if (popupGraphics == null || regionEnd <= regionStart) {
            return;
        }
        int start = Math.max(regionStart, 0);
        int end = Math.min(regionEnd, Math.min(buffer.capacity(), popupGraphics.capacity()));
        if (end <= start) {
            return;
        }
        MemoryUtil.memCopy(
                MemoryUtil.memAddress(buffer) + start,
                MemoryUtil.memAddress(popupGraphics) + start,
                end - start
        );
    }

    /** Byte offset of a pixel inside an RGBA paint buffer with the given row length. */
    private static int bufferOffset(int x, int y, int rowLength) {
        return (y * rowLength + x) << 2;
    }

    /** Selects the sub-rectangle of the unpack buffer that the next texture upload must read. */
    private static void selectUnpackRegion(int rowLength, int skipPixels, int skipRows) {
        RenderSystem.pixelStore(GL_UNPACK_ROW_LENGTH, rowLength);
        GlStateManager._pixelStore(GL_UNPACK_SKIP_PIXELS, skipPixels);
        GlStateManager._pixelStore(GL_UNPACK_SKIP_ROWS, skipRows);
    }

    /** Restores the unpack state everyone else expects, because it is global GL state. */
    private static void resetUnpackRegion() {
        selectUnpackRegion(0, 0, 0);
    }

    public void resize(int width, int height) {
        browser_rect_.setBounds(0, 0, width, height);
        wasResized(width, height);
    }

    // Inputs

    /** Returns {@code true} when the key carries a browser-control shortcut (without performing it). */
    private boolean isBrowserControlKey(int keyCode, int modifiers) {
        if (!browserControls) {
            return false;
        }
        if (modifiers == GLFW_MOD_CONTROL) {
            return keyCode == GLFW_KEY_R
                    || keyCode == GLFW_KEY_EQUAL
                    || keyCode == GLFW_KEY_MINUS
                    || keyCode == GLFW_KEY_0;
        }
        if (modifiers == GLFW_MOD_ALT) {
            return keyCode == GLFW_KEY_LEFT || keyCode == GLFW_KEY_RIGHT;
        }
        return false;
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
        if (modifiers == GLFW_MOD_CONTROL) {
            switch (keyCode) {
                case GLFW_KEY_R:
                    reload();
                    return true;
                case GLFW_KEY_EQUAL:
                    if (getZoomLevel() < MAX_ZOOM_LEVEL) {
                        setZoomLevel(getZoomLevel() + ZOOM_STEP);
                    }
                    return true;
                case GLFW_KEY_MINUS:
                    if (getZoomLevel() > -MAX_ZOOM_LEVEL) {
                        setZoomLevel(getZoomLevel() - ZOOM_STEP);
                    }
                    return true;
                case GLFW_KEY_0:
                    setZoomLevel(0);
                    return true;
                default:
                    return false;
            }
        }
        if (modifiers == GLFW_MOD_ALT) {
            switch (keyCode) {
                case GLFW_KEY_LEFT:
                    if (canGoBack()) {
                        goBack();
                        return true;
                    }
                    return false;
                case GLFW_KEY_RIGHT:
                    if (canGoForward()) {
                        goForward();
                        return true;
                    }
                    return false;
                default:
                    return false;
            }
        }
        return false;
    }

    public void sendKeyPress(int keyCode, long scanCode, int modifiers) {
        if (handleBrowserControlKey(keyCode, modifiers)) {
            return;
        }

        CefKeyEvent e = new CefKeyEvent(CefKeyEvent.KEY_PRESS, keyCode, (char) keyCode, modifiers);
        e.scancode = scanCode;
        sendKeyEvent(e);
    }

    public void sendKeyRelease(int keyCode, long scanCode, int modifiers) {
        // Shortcuts fire on press only; swallowing their release keeps CEF from seeing a lone key-up.
        if (isBrowserControlKey(keyCode, modifiers)) {
            return;
        }

        CefKeyEvent e = new CefKeyEvent(CefKeyEvent.KEY_RELEASE, keyCode, (char) keyCode, modifiers);
        e.scancode = scanCode;
        sendKeyEvent(e);
    }

    public void sendKeyTyped(char c, int modifiers) {
        // Typed characters mirror the shortcut keys; the press already performed the action.
        if (isBrowserControlKey(c, modifiers)) {
            return;
        }

        CefKeyEvent e = new CefKeyEvent(CefKeyEvent.KEY_TYPE, c, c, modifiers);
        sendKeyEvent(e);
    }

    public void sendMouseMove(int mouseX, int mouseY) {
        CefMouseEvent e = new CefMouseEvent(CefMouseEvent.MOUSE_MOVED, mouseX, mouseY, 0, 0, dragContext.getVirtualModifiers(btnMask));
        sendMouseEvent(e);

        if (dragContext.isDragging())
            this.dragTargetDragOver(new Point(mouseX, mouseY), 0, dragContext.getMask());
    }

    // TODO: it may be necessary to add modifiers here
    public void sendMousePress(int mouseX, int mouseY, int button) {
        // for some reason, middle and right are swapped in MC
        if (button == 1) button = 2;
        else if (button == 2) button = 1;

        if (button == 0) btnMask |= CefMouseEvent.BUTTON1_MASK;
        else if (button == 1) btnMask |= CefMouseEvent.BUTTON2_MASK;
        else if (button == 2) btnMask |= CefMouseEvent.BUTTON3_MASK;

        CefMouseEvent e = new CefMouseEvent(GLFW_PRESS, mouseX, mouseY, 1, button, btnMask);
        sendMouseEvent(e);
    }

    // TODO: it may be necessary to add modifiers here
    public void sendMouseRelease(int mouseX, int mouseY, int button) {
        // For some reason, middle and right are swapped in MC
        if (button == 1) button = 2;
        else if (button == 2) button = 1;

        if (button == 0 && (btnMask & CefMouseEvent.BUTTON1_MASK) != 0) btnMask ^= CefMouseEvent.BUTTON1_MASK;
        else if (button == 1 && (btnMask & CefMouseEvent.BUTTON2_MASK) != 0) btnMask ^= CefMouseEvent.BUTTON2_MASK;
        else if (button == 2 && (btnMask & CefMouseEvent.BUTTON3_MASK) != 0) btnMask ^= CefMouseEvent.BUTTON3_MASK;

        CefMouseEvent e = new CefMouseEvent(GLFW_RELEASE, mouseX, mouseY, 1, button, btnMask);
        sendMouseEvent(e);

        // drag&drop
        if (dragContext.isDragging()) {
            if (button == 0) {
                finishDragging(mouseX, mouseY);
            }
        }
    }

    // TODO: smooth scrolling
    public void sendMouseWheel(int mouseX, int mouseY, double amount, int modifiers) {
        if (browserControls) {
            if ((modifiers & GLFW_MOD_CONTROL) != 0) {
                if (amount > 0) {
                    if (getZoomLevel() < MAX_ZOOM_LEVEL) setZoomLevel(getZoomLevel() + ZOOM_STEP);
                } else if (getZoomLevel() > -MAX_ZOOM_LEVEL) setZoomLevel(getZoomLevel() - ZOOM_STEP);
                return;
            }
        }

        // macOS generally has a slow scroll speed that feels more natural with their magic mice / trackpads
        if (!MCEFPlatform.getPlatform().isMacOS()) {
            // This removes the feeling of "smooth scroll"
            if (amount < 0) {
                amount = Math.floor(amount);
            } else {
                amount = Math.ceil(amount);
            }

            // This feels about equivalent to chromium with smooth scrolling disabled -ds58
            amount = amount * WHEEL_SCROLL_MULTIPLIER;
        }

        CefMouseWheelEvent e = new CefMouseWheelEvent(CefMouseWheelEvent.WHEEL_UNIT_SCROLL, mouseX, mouseY, amount, modifiers);
        sendMouseWheelEvent(e);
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
            this.onCursorChange(this, dragContext.getVirtualCursor(dragContext.getActualCursor()));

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
        try {
            renderer.cleanup();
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
        cursorType = dragContext.getVirtualCursor(cursorType);
        cursorChangeListener.onCursorChange(cursorType);
        return super.onCursorChange(browser, cursorType);
    }

    public void setCursor(CefCursorType cursorType) {
        if (cursorType == CefCursorType.NONE) {
            GLFW.glfwSetInputMode(Minecraft.getInstance().getWindow().getWindow(), GLFW_CURSOR, GLFW_CURSOR_HIDDEN);
        } else {
            GLFW.glfwSetInputMode(Minecraft.getInstance().getWindow().getWindow(), GLFW_CURSOR, GLFW_CURSOR_NORMAL);
            GLFW.glfwSetCursor(Minecraft.getInstance().getWindow().getWindow(), MCEF.getGLFWCursorHandle(cursorType));
        }
    }
}
