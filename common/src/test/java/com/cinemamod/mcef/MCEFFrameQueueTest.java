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

import org.junit.jupiter.api.Test;

import java.awt.Rectangle;
import java.nio.ByteBuffer;
import java.nio.ReadOnlyBufferException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MCEFFrameQueueTest {
    private static final int WIDTH = 2;
    private static final int HEIGHT = 2;
    private static final int FRAME_BYTES = WIDTH * HEIGHT * 4;

    @Test
    void offerCopiesPixelsAndDoesNotRetainInputDirtyRects() {
        MCEFFrameQueue queue = new MCEFFrameQueue(2, 1024);
        ByteBuffer source = ByteBuffer.allocateDirect(FRAME_BYTES);
        for (int index = 0; index < FRAME_BYTES; index++) {
            source.put(index, (byte) index);
        }
        Rectangle dirty = new Rectangle(0, 0, 1, 1);
        Rectangle[] dirtyRects = {dirty};

        assertTrue(queue.offer(source, WIDTH, HEIGHT, dirtyRects));

        // CEF reuses its paint buffer; the queued copy must not observe later writes.
        for (int index = 0; index < FRAME_BYTES; index++) {
            source.put(index, (byte) 0x22);
        }
        dirty.setBounds(1, 1, 1, 1);
        dirtyRects[0] = null;

        MCEFFrameQueue.Frame frame = queue.poll();
        assertNotNull(frame);
        assertEquals(WIDTH, frame.width());
        assertEquals(HEIGHT, frame.height());
        assertEquals(FRAME_BYTES, frame.byteSize());
        for (int index = 0; index < FRAME_BYTES; index++) {
            assertEquals((byte) index, frame.pixels().get(index), "pixel " + index + " was not copied");
        }
        assertArrayEquals(new Rectangle[]{new Rectangle(0, 0, WIDTH, HEIGHT)}, frame.dirtyRects());
        Rectangle[] returnedRects = frame.dirtyRects();
        returnedRects[0].setBounds(-10, -10, 0, 0);
        assertArrayEquals(new Rectangle[]{new Rectangle(0, 0, WIDTH, HEIGHT)}, frame.dirtyRects());
        returnedRects[0] = null;
        assertArrayEquals(new Rectangle[]{new Rectangle(0, 0, WIDTH, HEIGHT)}, frame.dirtyRects());
        assertEquals(0, queue.size());
        assertEquals(0, queue.queuedBytes());
    }

    @Test
    void returnedRegionsReconstructLatestSnapshotAfterDroppingAnIntermediatePaint() {
        MCEFFrameQueue queue = new MCEFFrameQueue(1, 1024);
        SnapshotConsumer consumer = new SnapshotConsumer();

        // A/B/C are full snapshots; each paint changes a different pixel from its predecessor.
        assertTrue(queue.offer(snapshotWithPixels(11, 0, 0), 3, 1,
                new Rectangle[]{new Rectangle(0, 0, 1, 1)}));
        consumer.upload(queue.poll());
        assertTrue(queue.offer(snapshotWithPixels(11, 22, 0), 3, 1,
                new Rectangle[]{new Rectangle(1, 0, 1, 1)}));
        assertTrue(queue.offer(snapshotWithPixels(11, 22, 33), 3, 1,
                new Rectangle[]{new Rectangle(2, 0, 1, 1)}));

        assertEquals(1, queue.droppedFrames(), "B must be dropped before the consumer sees C");
        consumer.upload(queue.poll());
        assertArrayEquals(new byte[]{11, 11, 11, 11, 22, 22, 22, 22, 33, 33, 33, 33},
                consumer.pixels, "returned regions must include B's change even though only C survives");
        assertNull(queue.poll());
    }

    @Test
    void queuedPixelsAreReadOnly() {
        MCEFFrameQueue queue = new MCEFFrameQueue();
        assertTrue(queue.offer(ByteBuffer.allocateDirect(FRAME_BYTES), WIDTH, HEIGHT, null));

        MCEFFrameQueue.Frame frame = queue.poll();
        assertNotNull(frame);
        assertThrows(ReadOnlyBufferException.class, () -> frame.pixels().put(0, (byte) 0));
    }

    @Test
    void partialDirtyRectsStillAdvertiseTheWholeSnapshot() {
        MCEFFrameQueue queue = new MCEFFrameQueue();
        Rectangle first = new Rectangle(0, 0, 1, 1);
        Rectangle second = new Rectangle(1, 1, 1, 1);

        assertTrue(queue.offer(ByteBuffer.allocateDirect(FRAME_BYTES), WIDTH, HEIGHT,
                new Rectangle[]{first, second}));

        Rectangle[] rects = queue.poll().dirtyRects();
        assertArrayEquals(new Rectangle[]{new Rectangle(0, 0, WIDTH, HEIGHT)}, rects);
    }

    @Test
    void emptyDirtyRectsBecomeAFullFrame() {
        for (Rectangle[] dirtyRects : new Rectangle[][]{null, new Rectangle[0]}) {
            MCEFFrameQueue queue = new MCEFFrameQueue();
            assertTrue(queue.offer(snapshotWithPixels(1, 2, 3, 4), WIDTH, HEIGHT, dirtyRects));

            MCEFFrameQueue.Frame frame = queue.poll();
            assertNotNull(frame);
            assertArrayEquals(new Rectangle[]{new Rectangle(0, 0, WIDTH, HEIGHT)}, frame.dirtyRects());
            SnapshotConsumer consumer = new SnapshotConsumer();
            consumer.upload(frame);
            assertArrayEquals(new byte[]{1, 1, 1, 1, 2, 2, 2, 2, 3, 3, 3, 3, 4, 4, 4, 4},
                    consumer.pixels);
        }
    }

    @Test
    void firstFrameAndResizeReconstructPixelsOutsidePartialPaintRegions() {
        MCEFFrameQueue queue = new MCEFFrameQueue();
        SnapshotConsumer consumer = new SnapshotConsumer();
        assertTrue(queue.offer(snapshotWithPixels(1, 2, 3, 4), 2, 2,
                new Rectangle[]{new Rectangle(1, 1, 1, 1)}));
        consumer.upload(queue.poll());
        assertArrayEquals(new byte[]{1, 1, 1, 1, 2, 2, 2, 2, 3, 3, 3, 3, 4, 4, 4, 4},
                consumer.pixels, "the first texture must be initialized outside the paint region");

        // The shape changes even though the allocation size is unchanged.
        assertTrue(queue.offer(snapshotWithPixels(5, 6, 7, 8), 4, 1,
                new Rectangle[]{new Rectangle(3, 0, 1, 1)}));
        consumer.upload(queue.poll());
        assertEquals(4, consumer.width);
        assertEquals(1, consumer.height);
        assertArrayEquals(new byte[]{5, 5, 5, 5, 6, 6, 6, 6, 7, 7, 7, 7, 8, 8, 8, 8},
                consumer.pixels, "a resized texture also needs the whole snapshot");

        assertTrue(queue.offer(snapshotWithPixels(9), 1, 1, new Rectangle[0]));
        consumer.upload(queue.poll());
        assertArrayEquals(new byte[]{9, 9, 9, 9}, consumer.pixels);
    }

    @Test
    void sourcePositionLimitAndMarkArePreservedWhileCopyingFromIndexZero() {
        for (boolean direct : new boolean[]{false, true}) {
            ByteBuffer storage = direct ? ByteBuffer.allocateDirect(FRAME_BYTES + 4)
                    : ByteBuffer.allocate(FRAME_BYTES + 4);
            for (int index = 0; index < storage.capacity(); index++) {
                storage.put(index, (byte) (index + 1));
            }
            for (ByteBuffer source : new ByteBuffer[]{storage, storage.asReadOnlyBuffer()}) {
                source.limit(9).position(8).mark().position(9);
                MCEFFrameQueue queue = new MCEFFrameQueue();
                assertTrue(queue.offer(source, WIDTH, HEIGHT, null));
                assertEquals(9, source.position());
                assertEquals(9, source.limit());
                source.reset();
                assertEquals(8, source.position(), "offer must preserve the caller's mark");

                MCEFFrameQueue.Frame frame = queue.poll();
                assertNotNull(frame);
                ByteBuffer pixels = frame.pixels();
                assertTrue(pixels.isDirect());
                assertTrue(pixels.isReadOnly());
                assertEquals(0, pixels.position());
                assertEquals(FRAME_BYTES, pixels.limit());
                assertEquals(FRAME_BYTES, pixels.capacity());
                for (int index = 0; index < FRAME_BYTES; index++) {
                    assertEquals((byte) (index + 1), pixels.get(index));
                }
                pixels.limit(6).position(5);
                assertEquals(0, frame.pixels().position());
                assertEquals(FRAME_BYTES, frame.pixels().limit());
            }
        }
    }

    @Test
    void dropsOldestFramesWhenCountBoundIsReached() {
        MCEFFrameQueue queue = new MCEFFrameQueue(2, 1024);
        for (int value = 0; value < 4; value++) {
            assertTrue(queue.offer(frameWithFirstByte(value), WIDTH, HEIGHT, null));
            assertEquals(Math.min(value + 1, 2), queue.size());
            assertEquals(Math.min(value + 1, 2) * (long) FRAME_BYTES, queue.queuedBytes());
        }

        assertEquals(2, queue.size());
        assertEquals(2, queue.droppedFrames());
        assertEquals(2, queue.poll().pixels().get(0));
        assertEquals(3, queue.poll().pixels().get(0));
        assertNull(queue.poll());
    }

    @Test
    void dropsOldestFramesWhenByteBoundIsReached() {
        MCEFFrameQueue queue = new MCEFFrameQueue(10, FRAME_BYTES * 2L);
        for (int value = 0; value < 3; value++) {
            assertTrue(queue.offer(frameWithFirstByte(value), WIDTH, HEIGHT, null));
            assertEquals(Math.min(value + 1, 2), queue.size());
            assertEquals(Math.min(value + 1, 2) * (long) FRAME_BYTES, queue.queuedBytes());
        }

        assertEquals(2, queue.size());
        assertEquals(1, queue.droppedFrames());
        assertEquals(FRAME_BYTES * 2L, queue.queuedBytes());
        assertEquals(1, queue.poll().pixels().get(0));
        assertEquals(2, queue.poll().pixels().get(0));
    }

    @Test
    void rejectsFrameThatCanNeverFitTheByteBound() {
        MCEFFrameQueue queue = new MCEFFrameQueue(4, FRAME_BYTES - 1L);

        assertFalse(queue.offer(ByteBuffer.allocateDirect(FRAME_BYTES), WIDTH, HEIGHT, null));
        assertEquals(0, queue.size());
        assertEquals(0, queue.droppedFrames());
    }

    @Test
    void closeDropsPendingFramesAndRejectsLaterOffers() {
        MCEFFrameQueue queue = new MCEFFrameQueue();
        assertTrue(queue.offer(frameWithFirstByte(1), WIDTH, HEIGHT, null));

        queue.close();

        assertTrue(queue.isClosed());
        assertEquals(0, queue.size());
        assertNull(queue.poll());
        assertFalse(queue.offer(frameWithFirstByte(2), WIDTH, HEIGHT, null));
    }

    @Test
    void dropsEverythingButTheNewestWhenTheConsumerIsBlocked() {
        // Deterministic version: the producer finishes first, so overflow is guaranteed and a
        // drop-the-newest implementation cannot pass by accident.
        MCEFFrameQueue queue = new MCEFFrameQueue(4, 64);
        int frames = 500;
        for (int value = 0; value < frames; value++) {
            assertTrue(queue.offer(frameWithInt(value), 1, 1, null));
        }

        assertEquals(4, queue.size());
        assertEquals(frames - 4, queue.droppedFrames());

        int newest = -1;
        int consumed = 0;
        MCEFFrameQueue.Frame frame;
        while ((frame = queue.poll()) != null) {
            newest = frame.pixels().getInt(0);
            consumed++;
        }
        assertEquals(4, consumed);
        assertEquals(frames - 1, newest, "the newest frame must survive overflow");
    }

    @Test
    void concurrentProducerAndConsumerNeverLoseTheNewestFrame() throws Exception {
        MCEFFrameQueue queue = new MCEFFrameQueue(4, 64);
        int frames = 500;
        AtomicInteger newestSeen = new AtomicInteger(-1);
        AtomicInteger consumed = new AtomicInteger();
        AtomicReference<Throwable> producerFailure = new AtomicReference<>();
        AtomicReference<Throwable> consumerFailure = new AtomicReference<>();
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch producerDone = new CountDownLatch(1);

        Thread producer = new Thread(() -> {
            try {
                assertTrue(start.await(5, TimeUnit.SECONDS));
                for (int value = 0; value < frames && !Thread.currentThread().isInterrupted(); value++) {
                    assertTrue(queue.offer(frameWithInt(value), 1, 1, null));
                }
            } catch (Throwable error) {
                producerFailure.set(error);
            } finally {
                producerDone.countDown();
            }
        }, "mcef-frame-producer");

        Thread consumer = new Thread(() -> {
            try {
                assertTrue(start.await(5, TimeUnit.SECONDS));
                while (!Thread.currentThread().isInterrupted()) {
                    MCEFFrameQueue.Frame frame = queue.poll();
                    if (frame == null && producerDone.getCount() == 0L) {
                        // The producer may have enqueued its final frame after the empty poll
                        // but before this completion check. Re-poll after observing completion.
                        frame = queue.poll();
                        if (frame == null) {
                            return;
                        }
                    }
                    if (frame != null) {
                        int value = frame.pixels().getInt(0);
                        assertTrue(value > newestSeen.get(), "surviving frames must stay in FIFO order");
                        newestSeen.set(value);
                        consumed.incrementAndGet();
                    } else {
                        Thread.onSpinWait();
                    }
                }
            } catch (Throwable error) {
                consumerFailure.set(error);
            }
        }, "mcef-frame-consumer");

        // Interruptible loops plus unconditional cleanup prevent a failed assertion from leaving
        // a spinning thread behind. Daemon status is a final safeguard for a broken implementation.
        producer.setDaemon(true);
        consumer.setDaemon(true);
        try {
            producer.start();
            consumer.start();
            start.countDown();
            assertTrue(producerDone.await(5, TimeUnit.SECONDS), "producer did not finish");
            consumer.join(TimeUnit.SECONDS.toMillis(5));
            assertFalse(consumer.isAlive(), "consumer did not finish");
            assertNull(producerFailure.get(), () -> "producer failed: " + producerFailure.get());
            assertNull(consumerFailure.get(), () -> "consumer failed: " + consumerFailure.get());

            assertEquals(frames - 1, newestSeen.get(), "the newest frame must never be dropped");
            assertEquals(frames, consumed.get() + queue.droppedFrames(),
                    "every offered frame is either consumed or dropped");
            assertEquals(0, queue.size());
            assertEquals(0, queue.queuedBytes());
            assertEquals(0, queue.rejectedFrames());
        } finally {
            start.countDown();
            queue.close();
            producer.interrupt();
            consumer.interrupt();
            producer.join(TimeUnit.SECONDS.toMillis(5));
            consumer.join(TimeUnit.SECONDS.toMillis(5));
            assertFalse(producer.isAlive(), "producer survived cleanup");
            assertFalse(consumer.isAlive(), "consumer survived cleanup");
        }
    }

    @Test
    void countsFramesThatCanNeverFitTheByteBound() {
        MCEFFrameQueue queue = new MCEFFrameQueue(4, FRAME_BYTES - 1L);

        assertFalse(queue.offer(ByteBuffer.allocateDirect(FRAME_BYTES), WIDTH, HEIGHT, null));
        assertFalse(queue.offer(ByteBuffer.allocateDirect(FRAME_BYTES), WIDTH, HEIGHT, null));

        assertEquals(2, queue.rejectedFrames());
        assertEquals(0, queue.droppedFrames());
        assertEquals(0, queue.size());
    }

    @Test
    void toleratesOddDirtyRectsAndUploadsTheWholeSnapshot() {
        MCEFFrameQueue queue = new MCEFFrameQueue();
        Rectangle partiallyOutside = new Rectangle(1, 1, 3, 3);
        Rectangle zeroSized = new Rectangle(0, 0, 0, 1);
        Rectangle fullyOutside = new Rectangle(WIDTH, HEIGHT, 2, 2);

        // Throwing here would unwind into CEF's native paint callback, so odd rects are tolerated.
        assertTrue(queue.offer(snapshotWithPixels(1, 2, 3, 4), WIDTH, HEIGHT,
                new Rectangle[]{partiallyOutside, zeroSized, fullyOutside, null,
                        new Rectangle(0, 0, -1, 1),
                        new Rectangle(Integer.MAX_VALUE, Integer.MIN_VALUE, Integer.MAX_VALUE, 1)}));

        MCEFFrameQueue.Frame frame = queue.poll();
        assertNotNull(frame);
        assertArrayEquals(new Rectangle[]{new Rectangle(0, 0, WIDTH, HEIGHT)}, frame.dirtyRects());
        assertEquals(new Rectangle(1, 1, 3, 3), partiallyOutside, "input rectangles must not be mutated");
        SnapshotConsumer consumer = new SnapshotConsumer();
        consumer.upload(frame);
        assertArrayEquals(new byte[]{1, 1, 1, 1, 2, 2, 2, 2, 3, 3, 3, 3, 4, 4, 4, 4},
                consumer.pixels);
    }

    @Test
    void fallsBackToFullFrameWhenEveryDirtyRectIsUnusable() {
        MCEFFrameQueue queue = new MCEFFrameQueue();
        assertTrue(queue.offer(ByteBuffer.allocateDirect(FRAME_BYTES), WIDTH, HEIGHT,
                new Rectangle[]{null, new Rectangle(0, 0, 0, 0)}));

        MCEFFrameQueue.Frame frame = queue.poll();
        assertNotNull(frame);
        assertEquals(new Rectangle(0, 0, WIDTH, HEIGHT), frame.dirtyRects()[0]);
    }

    @Test
    void rejectsDimensionProductsBeforeIntOrByteCountOverflow() {
        MCEFFrameQueue queue = new MCEFFrameQueue(2, Long.MAX_VALUE);
        assertTrue(queue.offer(frameWithFirstByte(7), WIDTH, HEIGHT, null));
        int[][] dimensions = {
                {65536, 65536},
                {Integer.MAX_VALUE / 4 + 1, 1},
                {Integer.MAX_VALUE, 1},
                {1, Integer.MAX_VALUE},
                {Integer.MAX_VALUE, Integer.MAX_VALUE}
        };
        for (int[] size : dimensions) {
            IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                    () -> queue.offer(ByteBuffer.allocate(4), size[0], size[1], null));
            assertTrue(error.getMessage().startsWith("Frame is too large to copy:"),
                    "oversized dimensions must fail before buffer validation or allocation");
        }
        assertEquals(0, queue.rejectedFrames(), "invalid dimensions are not byte-bound rejections");
        assertEquals(0, queue.droppedFrames());
        assertEquals(1, queue.size());
        assertEquals(FRAME_BYTES, queue.queuedBytes());
        assertEquals(7, queue.poll().pixels().get(0));
    }

    @Test
    void rejectedFrameDoesNotEvictAnAcceptedSnapshot() {
        MCEFFrameQueue queue = new MCEFFrameQueue(1, FRAME_BYTES);
        assertTrue(queue.offer(frameWithFirstByte(7), WIDTH, HEIGHT, null));
        assertFalse(queue.offer(ByteBuffer.allocateDirect(FRAME_BYTES * 2), WIDTH * 2, HEIGHT, null));

        assertEquals(1, queue.rejectedFrames());
        assertEquals(0, queue.droppedFrames());
        assertEquals(1, queue.size());
        assertEquals(FRAME_BYTES, queue.queuedBytes());
        assertEquals(7, queue.poll().pixels().get(0));
    }

    @Test
    void byteBoundAccountsForDifferentSnapshotSizes() {
        MCEFFrameQueue queue = new MCEFFrameQueue(4, 20);
        assertTrue(queue.offer(snapshotWithPixels(1, 1), 2, 1, null));
        assertTrue(queue.offer(snapshotWithPixels(2, 2, 2), 3, 1, null));
        assertEquals(20, queue.queuedBytes());
        assertTrue(queue.offer(snapshotWithPixels(3, 3, 3, 3), 2, 2, null));
        assertEquals(2, queue.droppedFrames());
        assertEquals(1, queue.size());
        assertEquals(16, queue.queuedBytes());
        assertTrue(queue.offer(snapshotWithPixels(4), 1, 1, null));
        assertEquals(2, queue.size());
        assertEquals(20, queue.queuedBytes());
        assertEquals(3, queue.poll().pixels().get(0));
        assertEquals(4, queue.queuedBytes());
        assertEquals(4, queue.poll().pixels().get(0));
        assertEquals(0, queue.queuedBytes());
        assertNull(queue.poll());
        assertEquals(0, queue.rejectedFrames());
    }

    @Test
    void closedQueueShortCircuitsValidationAndKeepsOverflowAndRejectionCounts() {
        MCEFFrameQueue queue = new MCEFFrameQueue(1, FRAME_BYTES);
        assertTrue(queue.offer(frameWithFirstByte(1), WIDTH, HEIGHT, null));
        assertTrue(queue.offer(frameWithFirstByte(2), WIDTH, HEIGHT, null));
        assertFalse(queue.offer(ByteBuffer.allocateDirect(FRAME_BYTES * 2), WIDTH * 2, HEIGHT, null));
        queue.close();
        queue.close();

        assertFalse(queue.offer(null, 0, -1, null));
        assertFalse(queue.offer(null, Integer.MAX_VALUE, Integer.MAX_VALUE, null));
        assertFalse(queue.offer(ByteBuffer.allocateDirect(FRAME_BYTES * 2), WIDTH * 2, HEIGHT, null));
        assertTrue(queue.isClosed());
        assertEquals(0, queue.size());
        assertEquals(0, queue.queuedBytes());
        assertNull(queue.poll());
        assertEquals(1, queue.droppedFrames(), "close is not an overflow eviction");
        assertEquals(1, queue.rejectedFrames(), "closed offers are not byte-bound rejections");
    }

    @Test
    void polledSnapshotsRemainReadableAfterLaterOffersAndClose() {
        MCEFFrameQueue queue = new MCEFFrameQueue(1, FRAME_BYTES);
        assertTrue(queue.offer(frameWithFirstByte(1), WIDTH, HEIGHT, null));
        MCEFFrameQueue.Frame first = queue.poll();
        assertNotNull(first);
        assertEquals(0, queue.queuedBytes());
        assertTrue(queue.offer(frameWithFirstByte(2), WIDTH, HEIGHT, null));
        MCEFFrameQueue.Frame second = queue.poll();
        assertNotNull(second);
        assertTrue(queue.offer(frameWithFirstByte(3), WIDTH, HEIGHT, null));
        queue.close();

        assertEquals(1, first.pixels().get(0));
        assertEquals(2, second.pixels().get(0));
        assertThrows(ReadOnlyBufferException.class, () -> first.pixels().put(0, (byte) 9));
        assertEquals(0, queue.queuedBytes());
        assertEquals(0, queue.droppedFrames());
        assertEquals(0, queue.rejectedFrames());
    }

    @Test
    void rejectsInvalidFrames() {
        MCEFFrameQueue queue = new MCEFFrameQueue();

        assertThrows(IllegalArgumentException.class,
                () -> queue.offer(ByteBuffer.allocateDirect(FRAME_BYTES), 0, HEIGHT, null));
        assertThrows(IllegalArgumentException.class,
                () -> queue.offer(ByteBuffer.allocateDirect(FRAME_BYTES), WIDTH, 0, null));
        assertThrows(IllegalArgumentException.class,
                () -> queue.offer(ByteBuffer.allocateDirect(FRAME_BYTES), -WIDTH, -HEIGHT, null));
        assertThrows(IllegalArgumentException.class,
                () -> queue.offer(null, WIDTH, HEIGHT, null));
        assertThrows(IllegalArgumentException.class,
                () -> queue.offer(ByteBuffer.allocateDirect(FRAME_BYTES - 1), WIDTH, HEIGHT, null));
        assertThrows(IllegalArgumentException.class, () -> new MCEFFrameQueue(0, 1024));
        assertThrows(IllegalArgumentException.class, () -> new MCEFFrameQueue(2, 3));
    }

    @Test
    void releasedFramesReturnBuffersToThePoolAndReuseThem() {
        MCEFFrameQueue queue = new MCEFFrameQueue(2, 1024);
        assertTrue(queue.offer(snapshotWithPixels(1, 2, 3, 4), WIDTH, HEIGHT, null));
        MCEFFrameQueue.Frame frame = queue.poll();
        assertNotNull(frame);
        assertEquals(0, queue.pooledBuffers());
        frame.release();
        assertEquals(1, queue.pooledBuffers());
        assertEquals(FRAME_BYTES, queue.pooledBytes());
        assertThrows(IllegalStateException.class, frame::pixels);
        frame.release();
        assertEquals(1, queue.pooledBuffers(), "double release must not duplicate pooled buffers");

        assertTrue(queue.offer(snapshotWithPixels(5, 6, 7, 8), WIDTH, HEIGHT, null));
        assertEquals(0, queue.pooledBuffers(), "a new offer should reuse the pooled buffer");
        MCEFFrameQueue.Frame next = queue.poll();
        assertNotNull(next);
        assertEquals(5, next.pixels().get(0));
    }

    @Test
    void droppedFramesAreRecycledForLaterOffers() {
        MCEFFrameQueue queue = new MCEFFrameQueue(1, 1024);
        assertTrue(queue.offer(snapshotWithPixels(1, 1, 1, 1), WIDTH, HEIGHT, null));
        assertTrue(queue.offer(snapshotWithPixels(2, 2, 2, 2), WIDTH, HEIGHT, null));
        assertEquals(1, queue.droppedFrames());
        assertEquals(1, queue.pooledBuffers());

        assertTrue(queue.offer(snapshotWithPixels(3, 3, 3, 3), WIDTH, HEIGHT, null));
        assertEquals(2, queue.droppedFrames());
        assertEquals(1, queue.pooledBuffers(), "dropping B recycles its buffer while C took the pooled one");
        MCEFFrameQueue.Frame frame = queue.poll();
        assertNotNull(frame);
        assertEquals(3, frame.pixels().get(0));
        frame.release();
    }

    @Test
    void closeClearsQueuedFramesAndPooledBuffers() {
        MCEFFrameQueue queue = new MCEFFrameQueue(2, 1024);
        assertTrue(queue.offer(snapshotWithPixels(1, 2, 3, 4), WIDTH, HEIGHT, null));
        MCEFFrameQueue.Frame frame = queue.poll();
        assertNotNull(frame);
        frame.release();
        assertTrue(queue.offer(snapshotWithPixels(5, 6, 7, 8), WIDTH, HEIGHT, null));

        queue.close();

        assertEquals(0, queue.size());
        assertEquals(0, queue.queuedBytes());
        assertEquals(0, queue.pooledBuffers());
        assertEquals(0, queue.pooledBytes());
        assertNull(queue.poll());
        assertFalse(queue.offer(snapshotWithPixels(9, 9, 9, 9), WIDTH, HEIGHT, null));
    }

    @Test
    void drainToSubmitsFramesOnTheCallerThreadAndReleasesThem() {
        MCEFFrameQueue queue = new MCEFFrameQueue(3, 1024);
        assertTrue(queue.offer(snapshotWithPixels(1, 1, 1, 1), WIDTH, HEIGHT, null));
        assertTrue(queue.offer(snapshotWithPixels(2, 2, 2, 2), WIDTH, HEIGHT, null));
        List<Integer> seen = new ArrayList<>();
        MCEFFrameConsumer consumer = new MCEFFrameConsumer() {
            @Override
            public void submit(MCEFFrameSnapshot snapshot) {
                seen.add((int) snapshot.pixels().get(0));
                assertArrayEquals(new Rectangle[]{new Rectangle(0, 0, WIDTH, HEIGHT)}, snapshot.dirtyRects());
            }

            @Override
            public void close() {
            }
        };

        assertEquals(2, queue.drainTo(consumer));
        assertEquals(List.of(1, 2), seen);
        assertEquals(0, queue.size());
        assertEquals(2, queue.pooledBuffers());
    }

    @Test
    void frameReleasedAfterCloseDoesNotRefillThePool() {
        MCEFFrameQueue queue = new MCEFFrameQueue(2, 1024);
        assertTrue(queue.offer(snapshotWithPixels(1, 2, 3, 4), WIDTH, HEIGHT, null));
        MCEFFrameQueue.Frame frame = queue.poll();
        assertNotNull(frame);

        queue.close();
        frame.release();

        assertEquals(0, queue.pooledBuffers());
        assertEquals(0, queue.pooledBytes());
    }

    @Test
    void drainToReleasesFrameEvenWhenSubmitThrows() {
        MCEFFrameQueue queue = new MCEFFrameQueue(2, 1024);
        assertTrue(queue.offer(snapshotWithPixels(1, 1, 1, 1), WIDTH, HEIGHT, null));
        MCEFFrameConsumer failing = new MCEFFrameConsumer() {
            @Override
            public void submit(MCEFFrameSnapshot snapshot) {
                throw new IllegalStateException("boom");
            }

            @Override
            public void close() {
            }
        };

        assertThrows(IllegalStateException.class, () -> queue.drainTo(failing));
        assertEquals(1, queue.pooledBuffers());
    }

    private static ByteBuffer snapshotWithPixels(int... values) {
        ByteBuffer source = ByteBuffer.allocateDirect(values.length * 4);
        for (int value : values) {
            for (int channel = 0; channel < 4; channel++) {
                source.put((byte) value);
            }
        }
        return source.flip();
    }

    /** Simulates a GL consumer that uploads exactly the queue's advertised regions. */
    private static final class SnapshotConsumer {
        private int width;
        private int height;
        private byte[] pixels = new byte[0];

        void upload(MCEFFrameQueue.Frame frame) {
            assertNotNull(frame);
            if (width != frame.width() || height != frame.height()) {
                width = frame.width();
                height = frame.height();
                pixels = new byte[width * height * 4];
            }
            ByteBuffer snapshot = frame.pixels();
            for (Rectangle rect : frame.dirtyRects()) {
                for (int y = rect.y; y < rect.y + rect.height; y++) {
                    int start = (y * width + rect.x) * 4;
                    for (int offset = start; offset < start + rect.width * 4; offset++) {
                        pixels[offset] = snapshot.get(offset);
                    }
                }
            }
        }
    }

    private static ByteBuffer frameWithFirstByte(int value) {
        ByteBuffer source = ByteBuffer.allocateDirect(FRAME_BYTES);
        source.put(0, (byte) value);
        return source;
    }

    private static ByteBuffer frameWithInt(int value) {
        ByteBuffer source = ByteBuffer.allocateDirect(4);
        source.putInt(0, value);
        return source;
    }
}
