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

import java.util.Locale;
import java.util.Map;

public enum MCEFPlatform {
    LINUX_AMD64,
    LINUX_ARM64,
    WINDOWS_AMD64,
    WINDOWS_ARM64,
    MACOS_AMD64,
    MACOS_ARM64,
    ANDROID_AMD64,
    ANDROID_ARM64;

    private static final Map<OsFamily, MCEFPlatform> AMD64_PLATFORMS = Map.of(
            OsFamily.LINUX, LINUX_AMD64,
            OsFamily.WINDOWS, WINDOWS_AMD64,
            OsFamily.MACOS, MACOS_AMD64,
            OsFamily.ANDROID, ANDROID_AMD64);
    private static final Map<OsFamily, MCEFPlatform> ARM64_PLATFORMS = Map.of(
            OsFamily.LINUX, LINUX_ARM64,
            OsFamily.WINDOWS, WINDOWS_ARM64,
            OsFamily.MACOS, MACOS_ARM64,
            OsFamily.ANDROID, ANDROID_ARM64);

    private enum OsFamily {
        LINUX,
        WINDOWS,
        MACOS,
        ANDROID,
        UNKNOWN
    }

    private enum Architecture {
        AMD64,
        ARM64,
        UNKNOWN
    }

    public String getNormalizedName() {
        return name().toLowerCase(Locale.US);
    }

    public boolean isLinux() {
        return (this == LINUX_AMD64 || this == LINUX_ARM64);
    }

    public boolean isWindows() {
        return (this == WINDOWS_AMD64 || this == WINDOWS_ARM64);
    }

    public boolean isMacOS() {
        return (this == MACOS_AMD64 || this == MACOS_ARM64);
    }

    public boolean isAndroid() {
        return (this == ANDROID_AMD64 || this == ANDROID_ARM64);
    }

    /** Fails before the desktop-only JCEF loader can select a Linux archive for Android. */
    public void requireDesktopJcef() {
        if (isAndroid()) {
            throw new UnsupportedOperationException(
                    "MCEF cannot use the desktop JCEF backend on " + getNormalizedName()
                            + ": this version does not ship an Android-native browser backend. "
                            + "Use a supported desktop platform until an Android build is available; "
                            + "the linux_arm64 archive is not an Android replacement.");
        }
    }

    /**
     * Returns the platform reported by the current JVM without treating Android as desktop Linux.
     * FCL reports Android as {@code os.name=Linux} and exposes the Android release in
     * {@code os.version}; checking both values must happen before the Linux fallback.
     */
    public static MCEFPlatform getPlatform() {
        return resolve(
                System.getProperty("os.name", ""),
                System.getProperty("os.version", ""),
                System.getProperty("os.arch", ""));
    }

    static MCEFPlatform resolve(String osName, String osVersion, String architectureName) {
        String os = normalize(osName);
        String version = normalize(osVersion);
        String arch = normalize(architectureName);
        return platformFor(architecture(arch), osFamily(os, version), os, arch);
    }

    private static MCEFPlatform platformFor(Architecture architecture, OsFamily family, String os, String arch) {
        Map<OsFamily, MCEFPlatform> platforms = switch (architecture) {
            case AMD64 -> AMD64_PLATFORMS;
            case ARM64 -> ARM64_PLATFORMS;
            case UNKNOWN -> throw unsupported(os, arch);
        };
        MCEFPlatform platform = platforms.get(family);
        if (platform == null) {
            throw unsupported(os, arch);
        }
        return platform;
    }

    private static String normalize(String value) {
        return value == null ? "" : value.toLowerCase(Locale.US);
    }

    private static OsFamily osFamily(String os, String version) {
        if (os.startsWith("android") || (os.startsWith("linux") && version.startsWith("android-"))) {
            return OsFamily.ANDROID;
        }
        if (os.startsWith("linux")) {
            return OsFamily.LINUX;
        }
        if (os.startsWith("windows")) {
            return OsFamily.WINDOWS;
        }
        if (os.startsWith("mac os x") || os.startsWith("macos")) {
            return OsFamily.MACOS;
        }
        return OsFamily.UNKNOWN;
    }

    /**
     * Resolves the JVM architecture, accepting the aliases different JVM builds report for the same
     * architecture (e.g. {@code x86_64} on some Linux and all macOS builds vs. {@code amd64}).
     */
    private static Architecture architecture(String arch) {
        return switch (arch) {
            case "amd64", "x86_64", "x86-64" -> Architecture.AMD64;
            case "aarch64", "arm64" -> Architecture.ARM64;
            default -> Architecture.UNKNOWN;
        };
    }

    private static RuntimeException unsupported(String os, String arch) {
        return new IllegalStateException("Unsupported platform: " + os + " " + arch);
    }
}
