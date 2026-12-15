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

import org.lwjgl.system.MemoryUtil;

import java.awt.Rectangle;
import java.nio.ByteBuffer;

/** Allocation and pixel-copy helpers for the cached popup surface. */
final class MCEFPopupBuffer {
    static final long MAX_BYTES = 64L * 1024 * 1024;
    private static final int BYTES_PER_PIXEL = 4;

    private MCEFPopupBuffer() {
    }

    /**
     * Allocates a direct BGRA buffer for a popup size, or returns {@code null} when the size is
     * invalid, overflows, or exceeds {@link #MAX_BYTES}.
     */
    static ByteBuffer allocate(Rectangle size) {
        if (size == null || size.width <= 0 || size.height <= 0) {
            return null;
        }
        long pixels = (long) size.width * size.height;
        if (pixels > MAX_BYTES / BYTES_PER_PIXEL) {
            return null;
        }
        return ByteBuffer.allocateDirect((int) (pixels * BYTES_PER_PIXEL));
    }

    /**
     * Copies every dirty rectangle's bounding byte range from the CEF paint buffer into the cached
     * popup buffer. Regions are clamped to both buffer capacities.
     */
    static void copyDirtyRects(ByteBuffer source, ByteBuffer target, int rowLength, Rectangle[] dirtyRects) {
        if (source == null || target == null || dirtyRects == null || rowLength <= 0) {
            return;
        }
        long copyStart = source.capacity();
        long copyEnd = 0;
        for (Rectangle dirtyRect : dirtyRects) {
            if (dirtyRect == null) {
                continue;
            }
            long regionStart = bufferOffset(dirtyRect.x, dirtyRect.y, rowLength);
            if (regionStart < copyStart) {
                copyStart = regionStart;
            }
            long regionEnd = bufferOffset((long) dirtyRect.x + dirtyRect.width,
                    (long) dirtyRect.y + dirtyRect.height, rowLength);
            if (regionEnd > copyEnd) {
                copyEnd = regionEnd;
            }
        }
        copyRange(source, target, copyStart, copyEnd);
    }

    static void copyRange(ByteBuffer source, ByteBuffer target, long regionStart, long regionEnd) {
        long limit = Math.min(source.capacity(), target.capacity());
        long start = Math.max(regionStart, 0);
        long end = Math.min(regionEnd, limit);
        if (end <= start) {
            return;
        }
        MemoryUtil.memCopy(
                MemoryUtil.memAddress(source) + start,
                MemoryUtil.memAddress(target) + start,
                end - start
        );
    }

    /** Byte offset of a pixel inside a BGRA paint buffer with the given row length. */
    static long bufferOffset(long x, long y, long rowLength) {
        return (y * rowLength + x) * BYTES_PER_PIXEL;
    }
}
