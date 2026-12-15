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
import java.util.Objects;

public class MCEFRenderer {
    private final boolean transparent;
    private final int[] textureID = new int[1];
    private final MCEFTextureOps textureOps;

    protected MCEFRenderer(boolean transparent) {
        this(transparent, new MCEFDesktopTextureOps());
    }

    MCEFRenderer(boolean transparent, MCEFTextureOps textureOps) {
        this.transparent = transparent;
        this.textureOps = Objects.requireNonNull(textureOps, "textureOps");
    }

    public void initialize() {
        textureID[0] = textureOps.createTexture();
    }

    public int getTextureID() {
        return textureID[0];
    }

    public boolean isTransparent() {
        return transparent;
    }

    protected void cleanup() {
        if (textureID[0] != 0) {
            textureOps.deleteTexture(textureID[0]);
            textureID[0] = 0;
        }
    }

    protected void onPaint(ByteBuffer buffer, int width, int height) {
        if (textureID[0] == 0) return;
        textureOps.uploadFull(textureID[0], transparent, buffer, width, height);
    }

    protected void onPaint(ByteBuffer buffer, int x, int y, int width, int height) {
        if (textureID[0] == 0) return;
        textureOps.uploadRegion(buffer, x, y, width, height);
    }
}
