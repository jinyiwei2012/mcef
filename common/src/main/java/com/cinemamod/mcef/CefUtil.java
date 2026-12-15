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
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * This class mostly just interacts with org.cef.* for internal use in {@link MCEF}
 */
final class CefUtil {
    private CefUtil() {
    }

    private static boolean init;
    private static CefApp cefAppInstance;
    private static CefClient cefClientInstance;

    private static final Path CACHE_PATH = MCEFPaths.cacheDirectory();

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
        File platformDirectory = new File(System.getProperty("mcef.libraries.path"), platform.getNormalizedName());
        if (platform.isLinux()) {
            setUnixExecutable(new File(platformDirectory, LINUX_HELPER));
        } else if (platform.isMacOS()) {
            for (String helper : MACOS_HELPERS) {
                setUnixExecutable(new File(platformDirectory, helper));
            }
        }
    }

    static boolean init() {
        try {
            return initInternal();
        } catch (RuntimeException | LinkageError error) {
            MCEF.markInitializationFailed(error);
            MCEF.getLogger().error("Could not initialize CEF", error);
            return false;
        }
    }

    private static boolean initInternal() {
        MCEFPlatform platform = MCEFPlatform.getPlatform();
        platform.requireDesktopJcef();

        ensureHelpersExecutable(platform);

        List<String> cefSwitchesList = new ArrayList<>(List.of(
                "--autoplay-policy=no-user-gesture-required",
                "--disable-web-security",
                "--enable-widevine-cdm"
        ));

        // Handle GPU switch based on environment detection
        if (shouldDisableGpu(platform)) {
            cefSwitchesList.add("--disable-gpu");
        }

        String[] cefSwitches = cefSwitchesList.toArray(new String[0]);

        if (!CefApp.startup(cefSwitches)) {
            MCEF.markInitializationFailed(new IllegalStateException("CefApp.startup returned false"));
            return false;
        }

        MCEFSettings settings = MCEF.getSettings();
        validateSettings(settings);

        CefSettings cefSettings = new CefSettings();
        cefSettings.windowless_rendering_enabled = true;
        if (settings.isUsingCache()) cefSettings.cache_path = CACHE_PATH.toAbsolutePath().toString(); // jcef wants an absolute path, so make sure it's absolute
        cefSettings.background_color = cefSettings.new ColorType(0, 255, 255, 255);
        // Set the user agent if there's one defined in MCEFSettings
        if (settings.getUserAgent() != null) {
            cefSettings.user_agent = settings.getUserAgent();
        } else {
            // If there is no custom defined user agent, set a user agent product.
            // Work around for Google sign-in "This browser or app may not be secure."
            cefSettings.user_agent_product = "MCEF/2";
        }

        cefAppInstance = CefApp.getInstance(cefSwitches, cefSettings);
        cefClientInstance = cefAppInstance.createClient();

        return init = true;
    }

    private static void validateSettings(MCEFSettings settings) {
        String mirror = settings.getDownloadMirror();
        if (mirror == null || mirror.isBlank()) {
            MCEF.getLogger().warn("Download mirror is null or blank, using default");
        }
        // Additional validation could go here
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
        init = false;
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

    static boolean isInit() {
        return init;
    }

    static CefApp getCefApp() {
        return cefAppInstance;
    }

    static CefClient getCefClient() {
        return cefClientInstance;
    }
}
