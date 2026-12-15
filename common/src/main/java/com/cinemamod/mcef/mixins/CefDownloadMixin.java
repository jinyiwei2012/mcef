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

package com.cinemamod.mcef.mixins;

import com.cinemamod.mcef.MCEF;
import com.cinemamod.mcef.MCEFDownloader;
import com.cinemamod.mcef.MCEFPaths;
import com.cinemamod.mcef.MCEFPlatform;
import com.cinemamod.mcef.MCEFSettings;
import com.cinemamod.mcef.internal.MCEFDownloadListener;
import net.minecraft.client.resources.ClientPackSource;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * <p>
 * mcef.libraries.path is where MCEF will store any required binaries. By default,
 * /path/to/.minecraft/mods/mcef-libraries.
 * <p>
 * jcef.path is the location of the standard java-cef bundle. By default,
 * /path/to/mcef-libraries/<normalized platform name> where normalized platform name comes from
 * {@link MCEFPlatform#getNormalizedName()}. This is what java-cef uses internally to find the
 * installation. Also see {@link org.cef.CefApp}.
 */
@Mixin(ClientPackSource.class)
public class CefDownloadMixin {
    @Unique
    private static MCEFPlatform setupLibraryPath() throws IOException {
        MCEFPlatform platform = MCEFPlatform.getPlatform();
        platform.requireDesktopJcef();

        Path mcefLibrariesDir = MCEFPaths.librariesDirectory();
        Files.createDirectories(mcefLibrariesDir);

        System.setProperty("mcef.libraries.path", mcefLibrariesDir.toFile().getCanonicalPath());
        System.setProperty("jcef.path", mcefLibrariesDir
                .resolve(platform.getNormalizedName())
                .toFile().getCanonicalPath());
        return platform;
    }

    @Inject(at = @At("HEAD"), method = "<clinit>")
    private static void sinit(CallbackInfo callbackInfo) {
        final MCEFPlatform platform;
        try {
            platform = setupLibraryPath();
        } catch (IOException | RuntimeException | LinkageError error) {
            MCEFDownloadListener.INSTANCE.setFailed(true);
            MCEF.markInitializationFailed(error);
            MCEF.getLogger().error("Unable to configure MCEF library path", error);
            return;
        }

        Thread downloadThread = new Thread(() -> {
            String javaCefCommit;

            try {
                javaCefCommit = MCEF.getJavaCefCommit();
                MCEF.getLogger().info("java-cef commit: {}", javaCefCommit);
                MCEFSettings settings = MCEF.getSettings();
                MCEFDownloader downloader = new MCEFDownloader(
                        settings.getDownloadMirror(), javaCefCommit, MCEFPlatform.getPlatform());
                downloader.ensureJavaCefBuild(settings.isSkipDownload());
                MCEFDownloadListener.INSTANCE.setDone(true);
                MCEF.markLibrariesReady();
            } catch (IOException | RuntimeException | LinkageError error) {
                MCEF.getLogger().error("Failed to verify or install java-cef", error);
                MCEFDownloadListener.INSTANCE.setFailed(true);
                MCEF.markInitializationFailed(error);
            }
        }, "mcef-java-cef-installer");
        // Keep the installer off the critical path but let the JVM exit without waiting on it
        downloadThread.setDaemon(true);
        downloadThread.start();
    }
}
