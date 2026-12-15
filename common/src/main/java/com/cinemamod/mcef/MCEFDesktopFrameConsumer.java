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

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;

import static org.lwjgl.opengl.GL11.GL_UNPACK_ROW_LENGTH;
import static org.lwjgl.opengl.GL11.GL_UNPACK_SKIP_PIXELS;
import static org.lwjgl.opengl.GL11.GL_UNPACK_SKIP_ROWS;

/** Desktop render-thread consumer: uploads full BGRA snapshots into the renderer texture. */
final class MCEFDesktopFrameConsumer implements MCEFFrameConsumer {
    private final MCEFRenderer renderer;

    MCEFDesktopFrameConsumer(MCEFRenderer renderer) {
        this.renderer = renderer;
    }

    @Override
    public void submit(MCEFFrameSnapshot snapshot) {
        if (snapshot == null) {
            return;
        }
        try {
            if (renderer.getTextureID() != 0) {
                renderer.onPaint(snapshot.pixels(), snapshot.width(), snapshot.height());
            }
        } finally {
            resetUnpackRegion();
        }
    }

    @Override
    public void close() {
        renderer.cleanup();
    }

    /** Selects the sub-rectangle of the unpack buffer that the next texture upload must read. */
    static void selectUnpackRegion(int rowLength, int skipPixels, int skipRows) {
        RenderSystem.pixelStore(GL_UNPACK_ROW_LENGTH, rowLength);
        GlStateManager._pixelStore(GL_UNPACK_SKIP_PIXELS, skipPixels);
        GlStateManager._pixelStore(GL_UNPACK_SKIP_ROWS, skipRows);
    }

    /** Restores the unpack state everyone else expects, because it is global GL state. */
    static void resetUnpackRegion() {
        selectUnpackRegion(0, 0, 0);
    }
}
