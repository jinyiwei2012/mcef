package com.cinemamod.mcef;

import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

class MCEFFrameBufferPoolTest {
    @Test
    void reusesReleasedBuffersWhenTheyAreLargeEnough() {
        MCEFFrameBufferPool pool = new MCEFFrameBufferPool(64);
        ByteBuffer first = pool.acquire(16);
        assertEquals(16, first.capacity());
        pool.release(first);
        assertEquals(1, pool.pooledBuffers());
        assertEquals(16, pool.pooledBytes());

        ByteBuffer reused = pool.acquire(8);
        assertSame(first, reused);
        assertEquals(8, reused.limit());
        assertEquals(0, pool.pooledBuffers());
        assertEquals(0, pool.pooledBytes());
    }

    @Test
    void dropsBuffersBeyondTheBudgetAndAfterClose() {
        MCEFFrameBufferPool pool = new MCEFFrameBufferPool(32);
        ByteBuffer first = pool.acquire(24);
        ByteBuffer second = pool.acquire(16);
        pool.release(first);
        pool.release(second);
        assertEquals(1, pool.pooledBuffers());
        assertEquals(24, pool.pooledBytes());

        pool.close();
        assertEquals(0, pool.pooledBuffers());
        assertEquals(0, pool.pooledBytes());
        pool.release(first);
        assertEquals(0, pool.pooledBuffers());
        assertEquals(0, pool.pooledBytes());

        ByteBuffer afterClose = pool.acquire(8);
        assertEquals(8, afterClose.capacity());
        pool.release(afterClose);
        assertEquals(0, pool.pooledBuffers());
    }
}
