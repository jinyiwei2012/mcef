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

import org.cef.misc.CefCursorType;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class MCEFDragContextTest {
    @Test
    void mapsSingleDragOperations() {
        assertEquals(CefCursorType.NO_DROP.ordinal(), MCEFDragContext.cursorForOperation(
                MCEFDragContext.DRAG_OPERATION_NONE));
        assertEquals(CefCursorType.COPY.ordinal(), MCEFDragContext.cursorForOperation(
                MCEFDragContext.DRAG_OPERATION_COPY));
        assertEquals(CefCursorType.ALIAS.ordinal(), MCEFDragContext.cursorForOperation(
                MCEFDragContext.DRAG_OPERATION_LINK));
        assertEquals(CefCursorType.MOVE.ordinal(), MCEFDragContext.cursorForOperation(
                MCEFDragContext.DRAG_OPERATION_MOVE));
        assertEquals(CefCursorType.NO_DROP.ordinal(), MCEFDragContext.cursorForOperation(
                MCEFDragContext.DRAG_OPERATION_DELETE));
    }

    @Test
    void prefersMoveWhenOperationsAreCombined() {
        int copyAndMove = MCEFDragContext.DRAG_OPERATION_COPY | MCEFDragContext.DRAG_OPERATION_MOVE;
        assertEquals(CefCursorType.MOVE.ordinal(), MCEFDragContext.cursorForOperation(copyAndMove));

        int linkAndCopy = MCEFDragContext.DRAG_OPERATION_LINK | MCEFDragContext.DRAG_OPERATION_COPY;
        assertEquals(CefCursorType.COPY.ordinal(), MCEFDragContext.cursorForOperation(linkAndCopy));
    }

    @Test
    void leavesTheCursorAloneForUnknownOperations() {
        assertEquals(-1, MCEFDragContext.cursorForOperation(4));
    }

    @Test
    void treatsEveryOperationAsAMove() {
        // CEF reports "every operation" as all bits set, and moving is the most destructive option.
        assertEquals(CefCursorType.MOVE.ordinal(), MCEFDragContext.cursorForOperation(
                MCEFDragContext.DRAG_OPERATION_EVERY));
    }

    @Test
    void cursorIdMappingIsCentralised() {
        assertEquals(0, MCEFDragContext.cursorId(CefCursorType.POINTER));
        assertEquals(CefCursorType.NO_DROP.ordinal(), MCEFDragContext.cursorId(CefCursorType.NO_DROP));
        assertEquals(CefCursorType.MOVE.ordinal(), MCEFDragContext.cursorId(CefCursorType.MOVE));
    }

    @Test
    void virtualCursorForDoesNotMutateRememberedCursor() {
        MCEFDragContext context = new MCEFDragContext();
        assertEquals(7, context.virtualCursorFor(7));
        assertEquals(-1, context.getActualCursor());

        assertEquals(11, context.updateAndGetVirtualCursor(11));
        assertEquals(11, context.getActualCursor());
        assertEquals(7, context.virtualCursorFor(7));
        assertEquals(11, context.getActualCursor());
    }
}
