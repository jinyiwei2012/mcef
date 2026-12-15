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

import java.awt.Rectangle;
import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.Deque;

/**
 * Bounded hand-off of painted Chromium frames between a producer thread and the Minecraft
 * render thread, which owns the OpenGL context.
 *
 * <p>On desktop the CEF message loop is pumped from {@code GameRenderer.render}, so
 * {@link MCEFBrowser} can upload pixels immediately. An Android backend receives frames on a
 * thread that must never touch the game's GL context, so the pixels have to be copied out of the
 * short-lived CEF buffer and queued for the render thread to upload.
 *
 * <p>The queue is deliberately lossy in one direction only: when the producer outruns the
 * consumer, the <em>oldest</em> pending frames are dropped so that the newest frame always
 * survives. Each frame is a full BGRA snapshot and advertises the whole frame as dirty. CEF's
 * paint regions describe changes since the previous paint, not since the consumer's last upload;
 * preserving only those regions after a drop would leave stale pixels. Full-frame uploads also
 * make the first frame, resizing and empty paint regions independent of prior consumer state.
 *
 * <p>This type is thread-safe. {@link #offer} may be called from any producer thread;
 * {@link #poll} must be called by the thread that will upload the pixels.
 *
 * <p>The limits bound only pending frames and their bytes, not total live direct memory. Each
 * accepted frame owns a fresh direct buffer (~8 MiB at 1080p). Polled frames retained by consumers,
 * copies being made by concurrent producers, and discarded buffers awaiting garbage collection
 * and cleaner reclamation are outside those limits. Polling, dropping and closing only release
 * the queue's references; none explicitly frees a buffer. There is no live-buffer count or total
 * direct-memory bound, and no pooling or lease/release lifecycle is implied.
 */
final class MCEFFrameQueue {
    /** Two frames is enough to hide a scheduling hiccup without adding visible latency. */
    static final int DEFAULT_MAX_FRAMES = 2;
    /** About eight 1080p BGRA frames; bounds pending bytes only, not total direct memory. */
    static final long DEFAULT_MAX_BYTES = 64L * 1024 * 1024;

    private static final int BYTES_PER_PIXEL = 4;

    private final int maxFrames;
    private final long maxBytes;
    private final Deque<Frame> frames = new ArrayDeque<>();
    private long queuedBytes;
    private long droppedFrames;
    private long rejectedFrames;
    private volatile boolean closed;

    MCEFFrameQueue() {
        this(DEFAULT_MAX_FRAMES, DEFAULT_MAX_BYTES);
    }

    MCEFFrameQueue(int maxFrames, long maxBytes) {
        if (maxFrames < 1) {
            throw new IllegalArgumentException("maxFrames must be at least 1: " + maxFrames);
        }
        if (maxBytes < BYTES_PER_PIXEL) {
            throw new IllegalArgumentException("maxBytes must hold at least one pixel: " + maxBytes);
        }
        this.maxFrames = maxFrames;
        this.maxBytes = maxBytes;
    }

    /**
     * Copies one painted frame and enqueues it for the render thread.
     *
     * <p>The pixels are read from index {@code 0} of {@code source}, ignoring its current
     * position and limit: CEF hands over a whole-window buffer whose first pixel is the frame's
     * top-left. An Android adapter must therefore pass the full paint buffer, not a slice that
     * starts at a dirty rect.
     *
     * <p>The input {@code dirtyRects} are intentionally ignored: every snapshot is returned as
     * fully dirty, even for partial, null, empty or unusable paint regions. A queue consumer must
     * upload the whole snapshot it polls, including the first frame and frames after a resize.
     *
     * @param source the CEF paint buffer; only valid for the duration of the caller's callback
     * @param width frame width in pixels
     * @param height frame height in pixels
     * @param dirtyRects advisory CEF paint regions; tolerated but not retained or used for uploads
     * @return {@code true} when the frame was enqueued; {@code false} when the queue is closed or
     *         a single frame can never fit in {@link #maxBytes}
     * @throws IllegalArgumentException for invalid dimensions or a source buffer that is too small
     */
    boolean offer(ByteBuffer source, int width, int height, Rectangle[] dirtyRects) {
        if (closed) {
            return false;
        }
        if (width <= 0 || height <= 0) {
            throw new IllegalArgumentException("Frame must have positive dimensions: " + width + "x" + height);
        }
        long pixels = (long) width * height;
        // Check the pixel count before multiplying by four: even a long byte count can overflow
        // for two positive int dimensions, and ByteBuffer capacity must fit in an int anyway.
        if (pixels > Integer.MAX_VALUE / BYTES_PER_PIXEL) {
            throw new IllegalArgumentException("Frame is too large to copy: " + width + "x" + height);
        }
        long frameBytes = pixels * BYTES_PER_PIXEL;
        if (source == null) {
            throw new IllegalArgumentException("Frame buffer must not be null");
        }
        if (source.capacity() < frameBytes) {
            throw new IllegalArgumentException("Frame buffer holds " + source.capacity()
                    + " bytes, but " + width + "x" + height + " needs " + frameBytes);
        }
        if (frameBytes > maxBytes) {
            synchronized (this) {
                if (!closed) {
                    rejectedFrames++;
                }
            }
            return false;
        }

        ByteBuffer copy = ByteBuffer.allocateDirect((int) frameBytes);
        ByteBuffer view = source.duplicate();
        view.clear();
        view.limit((int) frameBytes);
        copy.put(view);
        copy.flip();

        Frame frame = new Frame(copy, width, height);
        synchronized (this) {
            if (closed) {
                return false;
            }
            frames.addLast(frame);
            queuedBytes += frameBytes;
            while (frames.size() > maxFrames || queuedBytes > maxBytes) {
                Frame dropped = frames.pollFirst();
                if (dropped == null) {
                    break;
                }
                queuedBytes -= dropped.byteSize();
                droppedFrames++;
            }
        }
        return true;
    }

    /** Removes and returns the oldest pending frame, or {@code null} when nothing is queued. */
    synchronized Frame poll() {
        Frame frame = frames.pollFirst();
        if (frame != null) {
            queuedBytes -= frame.byteSize();
        }
        return frame;
    }

    /** Clears pending references and rejects later offers; does not count as overflow or free buffers. */
    synchronized void close() {
        closed = true;
        frames.clear();
        queuedBytes = 0;
    }

    synchronized int size() {
        return frames.size();
    }

    synchronized long queuedBytes() {
        return queuedBytes;
    }

    /** Pending frames evicted by overflow; excludes frames cleared by close. */
    synchronized long droppedFrames() {
        return droppedFrames;
    }

    /** Valid frames refused by the byte bound; excludes invalid inputs and closed-queue offers. */
    synchronized long rejectedFrames() {
        return rejectedFrames;
    }

    synchronized boolean isClosed() {
        return closed;
    }

    /** One immutable painted frame, copied out of CEF's short-lived buffer. */
    static final class Frame {
        private final ByteBuffer pixels;
        private final int width;
        private final int height;

        Frame(ByteBuffer pixels, int width, int height) {
            this.pixels = pixels.asReadOnlyBuffer();
            this.width = width;
            this.height = height;
        }

        /** Read-only BGRA pixels, position {@code 0}, tightly packed with stride {@code width * 4}. */
        ByteBuffer pixels() {
            return pixels.asReadOnlyBuffer();
        }

        int width() {
            return width;
        }

        int height() {
            return height;
        }

        /** Full-snapshot upload region; fresh mutable values cannot change this frame's policy. */
        Rectangle[] dirtyRects() {
            return new Rectangle[]{new Rectangle(0, 0, width, height)};
        }

        long byteSize() {
            return (long) width * height * BYTES_PER_PIXEL;
        }
    }
}
