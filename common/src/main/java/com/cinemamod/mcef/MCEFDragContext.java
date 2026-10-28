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

import org.cef.callback.CefDragData;
import org.cef.misc.CefCursorType;

public class MCEFDragContext {
    /**
     * Drag operation flags as defined by
     * <a href="https://magpcss.org/ceforum/apidocs3/projects/(default)/cef_drag_operations_mask_t.html">
     * cef_drag_operations_mask_t</a>. The value CEF reports is a mask, so an operation can combine
     * several of these flags.
     */
    public static final int DRAG_OPERATION_NONE = 0;
    /** Drop as a copy of the dragged data. */
    public static final int DRAG_OPERATION_COPY = 1;
    /** Drop as a link/reference to the dragged data. */
    public static final int DRAG_OPERATION_LINK = 1 << 1;
    /** Move the dragged data. */
    public static final int DRAG_OPERATION_MOVE = 1 << 4;
    /** Delete the dragged data. */
    public static final int DRAG_OPERATION_DELETE = 1 << 5;
    /** Every operation is allowed; CEF reports this as {@code 0xFFFFFFFF}, i.e. all bits set. */
    public static final int DRAG_OPERATION_EVERY = ~0;

    private CefDragData dragData = null;
    private int dragMask = 0;
    private int cursorOverride = -1;
    private int actualCursor = -1;

    /**
     * Used to prevent re-selecting stuff while dragging
     * If the user is dragging, emulate having no buttons pressed
     *
     * @param btnMask the actual mask
     * @return a mask modified based on if the user is dragging
     */
    public int getVirtualModifiers(int btnMask) {
        return dragData != null ? 0 : btnMask;
    }

    /**
     * When the user is dragging, the browser-set cursor shouldn't be used
     * Instead the cursor should change based on what action would be performed when they release at the given location
     * However, the browser-set cursor also needs to be tracked, so this handles that as well
     *
     * @param cursorType the actual cursor type (should be the result of {@link MCEFDragContext#getActualCursor()} if you're just trying to see the current cursor)
     * @return the drag operation modified cursor if dragging, or the actual cursor if not
     */
    public int getVirtualCursor(int cursorType) {
        actualCursor = cursorType;
        if (cursorOverride != -1) cursorType = cursorOverride;
        return cursorType;
    }

    /**
     * Checks if a drag operation is currently happening
     *
     * @return true if the user is dragging, elsewise false
     */
    public boolean isDragging() {
        return dragData != null;
    }

    /**
     * Gets the {@link CefDragData} of the current drag operation
     *
     * @return the current drag operation's data
     */
    public CefDragData getDragData() {
        return dragData;
    }

    /**
     * Gets the allowed operation mask for this drag event
     *
     * @return a combination of the {@code DRAG_OPERATION_*} flags
     */
    public int getMask() {
        return dragMask;
    }

    /**
     * Gets the browser-set cursor
     *
     * @return the cursor that has been set by the browser, disregarding drag operations
     */
    public int getActualCursor() {
        return actualCursor;
    }

    public void startDragging(CefDragData dragData, int mask) {
        this.dragData = dragData;
        this.dragMask = mask;
    }

    public void stopDragging() {
        if (dragData != null) {
            dragData.dispose();
            dragData = null;
        }
        dragMask = 0;
        cursorOverride = -1;
    }

    /**
     * Updates the cursor that the current drag operation would end with.
     *
     * @param operation the drag operation mask CEF reported
     * @return whether the drag cursor changed to a cursor that should be applied
     */
    public boolean updateCursor(int operation) {
        if (dragData == null) return false;

        int currentOverride = cursorOverride;
        cursorOverride = cursorForOperation(operation);
        return currentOverride != cursorOverride && cursorOverride != -1;
    }

    /**
     * Maps a drag operation mask to the cursor that represents it. A move wins over a copy because
     * dropping the data is what the user ends up doing in both cases.
     */
    static int cursorForOperation(int operation) {
        if (operation == DRAG_OPERATION_NONE) {
            return CefCursorType.NO_DROP.ordinal();
        }
        if ((operation & DRAG_OPERATION_MOVE) != 0) {
            return CefCursorType.MOVE.ordinal();
        }
        if ((operation & DRAG_OPERATION_COPY) != 0) {
            return CefCursorType.COPY.ordinal();
        }
        if ((operation & DRAG_OPERATION_LINK) != 0) {
            return CefCursorType.ALIAS.ordinal();
        }
        if ((operation & DRAG_OPERATION_DELETE) != 0) {
            return CefCursorType.NO_DROP.ordinal();
        }
        return -1;
    }
}
