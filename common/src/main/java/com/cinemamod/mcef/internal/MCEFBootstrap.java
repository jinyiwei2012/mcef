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

package com.cinemamod.mcef.internal;

import com.cinemamod.mcef.MCEF;
import com.cinemamod.mcef.MCEFDownloader;
import com.cinemamod.mcef.MCEFLifecycle;
import com.cinemamod.mcef.MCEFPaths;
import com.cinemamod.mcef.MCEFPlatform;
import com.cinemamod.mcef.MCEFSettings;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Coordinates MCEF startup: library path setup, installer thread, screen routing, message-loop
 * pumping and shutdown. Mixins and screens only forward here so the startup flow lives in one
 * place that can be tested without Minecraft or native CEF.
 */
public final class MCEFBootstrap {
    public enum TickAction {
        NONE,
        INITIALIZE,
        LEAVE,
        SHOW_ERROR
    }

    public enum ScreenAction {
        ALLOW,
        SHOW_PREPARING,
        SHOW_ERROR
    }

    private static final AtomicBoolean ERROR_SCREEN_DISMISSED = new AtomicBoolean(false);

    private MCEFBootstrap() {
    }

    /** Called from the {@code ClientPackSource} class-init hook. */
    public static void startInstall() {
        final MCEFPlatform platform;
        try {
            platform = setupLibraryPath();
        } catch (IOException | RuntimeException | LinkageError error) {
            MCEF.markInitializationFailed(error);
            MCEF.getLogger().error("Unable to configure MCEF library path", error);
            return;
        }

        Thread downloadThread = new Thread(() -> install(platform), "mcef-java-cef-installer");
        // Keep the installer off the critical path but let the JVM exit without waiting on it
        downloadThread.setDaemon(true);
        downloadThread.start();
    }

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

    private static void install(MCEFPlatform platform) {
        try {
            String javaCefCommit = MCEF.getJavaCefCommit();
            MCEF.getLogger().info("java-cef commit: {}", javaCefCommit);
            MCEFSettings settings = MCEF.getSettings();
            MCEFDownloader downloader = new MCEFDownloader(settings, javaCefCommit, platform);
            downloader.ensureJavaCefBuild(settings.isSkipDownload());
            MCEF.markLibrariesReady();
        } catch (IOException | RuntimeException | LinkageError error) {
            MCEF.getLogger().error("Failed to verify or install java-cef", error);
            MCEF.markInitializationFailed(error);
        }
    }

    /** Maps the lifecycle state seen by the preparation screen to its next action. */
    public static TickAction tickAction(MCEFLifecycle.State state) {
        return switch (state) {
            case READY -> TickAction.INITIALIZE;
            case INITIALIZED, SHUTTING_DOWN, TERMINATED -> TickAction.LEAVE;
            case FAILED -> TickAction.SHOW_ERROR;
            case NOT_READY, INITIALIZING -> TickAction.NONE;
        };
    }

    public static TickAction tickAction() {
        return tickAction(MCEF.getLifecycleState());
    }

    public static boolean initialize() {
        return MCEF.initialize();
    }

    /**
     * Decides whether the screen guard should allow a screen transition or replace it. After a
     * failure the error screen keeps winning over other screen requests until the player dismisses
     * it, so a rapid boot sequence (e.g. QuickPlay's clearLevel + progress + connect screens) cannot
     * overwrite the error before it is visible.
     */
    public static ScreenAction screenAction(MCEFLifecycle.State state, boolean errorScreenDismissed,
                                            boolean allowDuringFailure) {
        return switch (state) {
            case INITIALIZED, SHUTTING_DOWN, TERMINATED -> ScreenAction.ALLOW;
            case FAILED -> (errorScreenDismissed || allowDuringFailure)
                    ? ScreenAction.ALLOW : ScreenAction.SHOW_ERROR;
            case NOT_READY, READY, INITIALIZING -> ScreenAction.SHOW_PREPARING;
        };
    }

    public static boolean isErrorScreenDismissed() {
        return ERROR_SCREEN_DISMISSED.get();
    }

    public static void markErrorScreenDismissed() {
        ERROR_SCREEN_DISMISSED.set(true);
    }

    public static void resetScreenStateForTests() {
        ERROR_SCREEN_DISMISSED.set(false);
    }

    public static void pumpMessageLoop() {
        MCEF.pumpMessageLoop();
    }

    public static void shutdown() {
        MCEF.shutdown();
    }
}
