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

import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Iterator;

/** Bounded pool of reusable direct buffers for frame snapshots. */
final class MCEFFrameBufferPool {
    private final long maxBytes;
    private final Deque<ByteBuffer> buffers = new ArrayDeque<>();
    private long pooledBytes;
    private boolean closed;

    MCEFFrameBufferPool(long maxBytes) {
        this.maxBytes = Math.max(0L, maxBytes);
    }

    /** Returns a buffer with at least {@code bytes} capacity, reusing a pooled buffer when possible. */
    ByteBuffer acquire(int bytes) {
        synchronized (this) {
            if (!closed) {
                for (Iterator<ByteBuffer> iterator = buffers.iterator(); iterator.hasNext(); ) {
                    ByteBuffer buffer = iterator.next();
                    if (buffer.capacity() >= bytes) {
                        iterator.remove();
                        pooledBytes -= buffer.capacity();
                        buffer.clear();
                        buffer.limit(bytes);
                        return buffer;
                    }
                }
            }
        }
        return ByteBuffer.allocateDirect(bytes);
    }

    /** Stores a buffer for reuse; drops it when the pool is closed or the budget is full. */
    void release(ByteBuffer buffer) {
        if (buffer == null || buffer.isReadOnly()) {
            return;
        }
        synchronized (this) {
            if (closed || pooledBytes + buffer.capacity() > maxBytes) {
                return;
            }
            buffer.clear();
            buffers.addLast(buffer);
            pooledBytes += buffer.capacity();
        }
    }

    /** Closes the pool for good: clears pooled buffers and rejects later releases. */
    synchronized void close() {
        closed = true;
        buffers.clear();
        pooledBytes = 0;
    }

    synchronized int pooledBuffers() {
        return buffers.size();
    }

    synchronized long pooledBytes() {
        return pooledBytes;
    }
}
