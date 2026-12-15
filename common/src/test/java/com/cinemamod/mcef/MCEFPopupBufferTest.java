package com.cinemamod.mcef;

import org.junit.jupiter.api.Test;

import java.awt.Rectangle;
import java.nio.ByteBuffer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

class MCEFPopupBufferTest {
    @Test
    void allocatesBgraBufferForValidPopupSizes() {
        ByteBuffer buffer = MCEFPopupBuffer.allocate(new Rectangle(4, 7, 3, 2));
        assertNotNull(buffer);
        assertEquals(3 * 2 * 4, buffer.capacity());
    }

    @Test
    void rejectsInvalidOverflowingAndOversizedPopupSizes() {
        assertNull(MCEFPopupBuffer.allocate(null));
        assertNull(MCEFPopupBuffer.allocate(new Rectangle(0, 0, 0, 4)));
        assertNull(MCEFPopupBuffer.allocate(new Rectangle(0, 0, -1, 4)));
        assertNull(MCEFPopupBuffer.allocate(new Rectangle(0, 0, 4097, 4096)));
        assertNull(MCEFPopupBuffer.allocate(new Rectangle(0, 0, Integer.MAX_VALUE, Integer.MAX_VALUE)));
    }

    @Test
    void computesPixelByteOffsets() {
        assertEquals(0, MCEFPopupBuffer.bufferOffset(0, 0, 4));
        assertEquals(36, MCEFPopupBuffer.bufferOffset(1, 2, 4));
        assertEquals(48, MCEFPopupBuffer.bufferOffset(0, 3, 4));
    }

    @Test
    void copiesOnlyTheClampedRequestedRange() {
        ByteBuffer source = ByteBuffer.allocateDirect(16);
        ByteBuffer target = ByteBuffer.allocateDirect(8);
        for (int i = 0; i < source.capacity(); i++) {
            source.put(i, (byte) i);
        }
        for (int i = 0; i < target.capacity(); i++) {
            target.put(i, (byte) 0);
        }

        MCEFPopupBuffer.copyRange(source, target, 4, 10);

        for (int i = 0; i < 4; i++) {
            assertEquals(0, target.get(i));
        }
        for (int i = 4; i < 8; i++) {
            assertEquals((byte) i, target.get(i));
        }
    }

    @Test
    void copiesDirtyRectangleRangesFromPaintBuffer() {
        ByteBuffer source = ByteBuffer.allocateDirect(64);
        ByteBuffer target = ByteBuffer.allocateDirect(16);
        for (int i = 0; i < source.capacity(); i++) {
            source.put(i, (byte) (i + 1));
        }
        for (int i = 0; i < target.capacity(); i++) {
            target.put(i, (byte) 0);
        }
        Rectangle[] dirtyRects = {
                new Rectangle(1, 0, 1, 1),
                new Rectangle(0, 1, 1, 1),
        };

        MCEFPopupBuffer.copyDirtyRects(source, target, 2, dirtyRects);

        for (int i = 0; i < 4; i++) {
            assertEquals(0, target.get(i));
        }
        for (int i = 4; i < 16; i++) {
            assertEquals(source.get(i), target.get(i));
        }
    }

    @Test
    void ignoresMissingBuffersAndEmptyDirtyRectSets() {
        ByteBuffer source = ByteBuffer.allocateDirect(16);
        ByteBuffer target = ByteBuffer.allocateDirect(16);
        for (int i = 0; i < source.capacity(); i++) {
            source.put(i, (byte) 1);
            target.put(i, (byte) 9);
        }
        MCEFPopupBuffer.copyDirtyRects(null, target, 2, new Rectangle[]{new Rectangle(0, 0, 1, 1)});
        MCEFPopupBuffer.copyDirtyRects(source, null, 2, new Rectangle[]{new Rectangle(0, 0, 1, 1)});
        MCEFPopupBuffer.copyDirtyRects(source, target, 2, null);
        MCEFPopupBuffer.copyDirtyRects(source, target, 2, new Rectangle[0]);
        for (int i = 0; i < target.capacity(); i++) {
            assertEquals(9, target.get(i));
        }
    }
}
