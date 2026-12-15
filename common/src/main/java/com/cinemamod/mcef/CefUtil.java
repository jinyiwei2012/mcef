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

import org.cef.CefApp;
import org.cef.CefClient;
import org.cef.CefSettings;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.attribute.PosixFilePermission;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * This class mostly just interacts with org.cef.* for internal use in {@link MCEF}
 */
final class CefUtil {
    private CefUtil() {
    }

    private static CefApp cefAppInstance;
    private static CefClient cefClientInstance;

    /** Linux helper binary, relative to the platform library directory. */
    private static final String LINUX_HELPER = "jcef_helper";

    /** macOS helper bundles, relative to the platform library directory. */
    private static final List<String> MACOS_HELPERS = List.of(
            "jcef_app.app/Contents/Frameworks/jcef Helper.app/Contents/MacOS/jcef Helper",
            "jcef_app.app/Contents/Frameworks/jcef Helper (GPU).app/Contents/MacOS/jcef Helper (GPU)",
            "jcef_app.app/Contents/Frameworks/jcef Helper (Plugin).app/Contents/MacOS/jcef Helper (Plugin)",
            "jcef_app.app/Contents/Frameworks/jcef Helper (Renderer).app/Contents/MacOS/jcef Helper (Renderer)"
    );

    private static void setUnixExecutable(File file) {
        Set<PosixFilePermission> perms = new HashSet<>();
        perms.add(PosixFilePermission.OWNER_READ);
        perms.add(PosixFilePermission.OWNER_WRITE);
        perms.add(PosixFilePermission.OWNER_EXECUTE);

        try {
            Files.setPosixFilePermissions(file.toPath(), perms);
        } catch (IOException e) {
            MCEF.getLogger().error("Failed to set {} as executable.", file, e);
        }
    }

    /** Marks the platform-specific helper binaries as executable. */
    private static void ensureHelpersExecutable(MCEFPlatform platform) {
        String librariesPath = System.getProperty("mcef.libraries.path");
        if (librariesPath == null) {
            throw new IllegalStateException("mcef.libraries.path is not configured");
        }
        File platformDirectory = new File(librariesPath, platform.getNormalizedName());
        if (platform.isLinux()) {
            setUnixExecutable(new File(platformDirectory, LINUX_HELPER));
        } else if (platform.isMacOS()) {
            for (String helper : MACOS_HELPERS) {
                setUnixExecutable(new File(platformDirectory, helper));
            }
        }
    }

    /**
     * Loads the CEF native libraries and creates the shared app/client. Failures are returned as
     * {@code false} or thrown to {@link MCEF#initialize()}, which owns failure publication.
     */
    static boolean init() {
        return initInternal();
    }

    private static boolean initInternal() {
        MCEFPlatform platform = MCEFPlatform.getPlatform();
        platform.requireDesktopJcef();

        ensureHelpersExecutable(platform);

        List<String> cefSwitchesList = MCEFCefConfig.switches(shouldDisableGpu(platform));
        String[] cefSwitches = cefSwitchesList.toArray(new String[0]);

        if (!CefApp.startup(cefSwitches)) {
            throw new IllegalStateException("CefApp.startup returned false");
        }

        MCEFSettings settings = MCEF.getSettings();

        CefSettings cefSettings = new CefSettings();
        cefSettings.windowless_rendering_enabled = true;
        if (settings.isUsingCache()) {
            // jcef wants an absolute path, so make sure it's absolute
            cefSettings.cache_path = MCEFCefConfig.cachePath(true, MCEFPaths.cacheDirectory());
        }
        cefSettings.background_color = cefSettings.new ColorType(0, 255, 255, 255);
        MCEFCefConfig.UserAgent userAgent = MCEFCefConfig.userAgent(settings.getUserAgent());
        // Without a custom user agent, set a product so Google sign-in does not reject "null".
        cefSettings.user_agent = userAgent.value();
        cefSettings.user_agent_product = userAgent.product();

        cefAppInstance = CefApp.getInstance(cefSwitches, cefSettings);
        cefClientInstance = cefAppInstance.createClient();

        return true;
    }

    /**
     * Decides whether GPU rendering should be disabled, either because the user asked for it or
     * because a Wayland session is detected on Linux (where CEF's GPU path is unreliable).
     */
    private static boolean shouldDisableGpu(MCEFPlatform platform) {
        if (Boolean.parseBoolean(System.getProperty("mcef.disable.gpu"))) {
            MCEF.getLogger().info("GPU rendering disabled via mcef.disable.gpu property");
            return true;
        }
        if (!platform.isLinux()) {
            return false;
        }
        String xdgSessionType = System.getenv("XDG_SESSION_TYPE");
        String waylandDisplay = System.getenv("WAYLAND_DISPLAY");
        if ("wayland".equalsIgnoreCase(xdgSessionType) || (waylandDisplay != null && !waylandDisplay.isBlank())) {
            MCEF.getLogger().info("Detected Wayland session, disabling GPU for compatibility");
            return true;
        }
        return false;
    }

    static void shutdown() {
        CefClient client = cefClientInstance;
        CefApp app = cefAppInstance;
        cefClientInstance = null;
        cefAppInstance = null;

        if (client != null) {
            try {
                client.dispose();
            } catch (RuntimeException | LinkageError error) {
                MCEF.getLogger().error("Could not dispose CEF client", error);
            }
        }
        if (app != null) {
            try {
                app.dispose();
            } catch (RuntimeException | LinkageError error) {
                MCEF.getLogger().error("Could not dispose CEF app", error);
            }
        }
    }

    static CefApp getCefApp() {
        return cefAppInstance;
    }

    static CefClient getCefClient() {
        return cefClientInstance;
    }
}
