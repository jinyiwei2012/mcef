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

import net.minecraft.client.Minecraft;

import java.nio.file.Path;

/** Canonical filesystem locations used by MCEF. */
public final class MCEFPaths {
    private MCEFPaths() {
    }

    public static Path gameDirectory() {
        return Minecraft.getInstance().gameDirectory.toPath().toAbsolutePath().normalize();
    }

    public static Path librariesDirectory() {
        return gameDirectory().resolve("mods").resolve("mcef-libraries");
    }

    public static Path cacheDirectory() {
        return gameDirectory().resolve("mods").resolve("mcef-cache");
    }

    public static Path settingsFile() {
        return gameDirectory().resolve("config").resolve("mcef").resolve("mcef.properties");
    }
}
