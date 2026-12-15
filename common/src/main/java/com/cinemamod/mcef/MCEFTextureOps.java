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

/** Injectable texture operations used by {@link MCEFRenderer}. */
interface MCEFTextureOps {
    /** Creates the 2D texture, configures its filters, and returns its id. */
    int createTexture();

    void deleteTexture(int textureId);

    /** Uploads a complete BGRA frame into {@code textureId}. */
    void uploadFull(int textureId, boolean transparent, ByteBuffer buffer, int width, int height);

    /** Uploads a BGRA sub-region into the currently bound texture. */
    void uploadRegion(ByteBuffer buffer, int x, int y, int width, int height);
}
