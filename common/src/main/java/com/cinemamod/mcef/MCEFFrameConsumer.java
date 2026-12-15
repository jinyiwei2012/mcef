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

/**
 * Render-thread sink for BGRA frame snapshots. The desktop browser uploads directly on the render
 * thread; an Android adapter can drain {@link MCEFFrameQueue} into this interface on its render
 * thread without touching GL state from the producer thread.
 */
interface MCEFFrameConsumer {
    /** Uploads a frame snapshot on the calling (render) thread. */
    void submit(MCEFFrameSnapshot snapshot);

    /** Notifies the consumer that the target framebuffer size changed. */
    default void resize(int width, int height) {
    }

    /** Releases render-thread resources owned by this consumer. */
    void close();
}
