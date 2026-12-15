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

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MCEFPlatformTest {
    @Test
    void desktopJcefGuardRejectsAndroid() {
        for (MCEFPlatform platform : new MCEFPlatform[]{MCEFPlatform.ANDROID_ARM64, MCEFPlatform.ANDROID_AMD64}) {
            UnsupportedOperationException error = assertThrows(UnsupportedOperationException.class,
                    platform::requireDesktopJcef);
            assertTrue(error.getMessage().contains(platform.getNormalizedName()));
            assertTrue(error.getMessage().contains("does not ship an Android-native browser backend"));
        }
        MCEFPlatform.LINUX_ARM64.requireDesktopJcef();
    }

    @Test
    void resolvesFclAndroidArm64BeforeLinuxFallback() {
        MCEFPlatform platform = MCEFPlatform.resolve("Linux", "Android-15", "arm64");

        assertEquals(MCEFPlatform.ANDROID_ARM64, platform);
        assertTrue(platform.isAndroid());
        assertEquals("android_arm64", platform.getNormalizedName());
    }

    @Test
    void getPlatformUsesFclAndroidProperties() {
        String oldOsName = System.getProperty("os.name");
        String oldOsVersion = System.getProperty("os.version");
        String oldOsArch = System.getProperty("os.arch");
        try {
            System.setProperty("os.name", "Linux");
            System.setProperty("os.version", "Android-15");
            System.setProperty("os.arch", "arm64");

            assertEquals(MCEFPlatform.ANDROID_ARM64, MCEFPlatform.getPlatform());
        } finally {
            restoreProperty("os.name", oldOsName);
            restoreProperty("os.version", oldOsVersion);
            restoreProperty("os.arch", oldOsArch);
        }
    }

    private static void restoreProperty(String key, String value) {
        if (value == null) {
            System.clearProperty(key);
        } else {
            System.setProperty(key, value);
        }
    }

    @Test
    void resolvesAndroidOsNameForArm64() {
        assertEquals(MCEFPlatform.ANDROID_ARM64,
                MCEFPlatform.resolve("Android", "15", "aarch64"));
    }

    @Test
    void preservesDesktopLinuxArm64Detection() {
        assertEquals(MCEFPlatform.LINUX_ARM64,
                MCEFPlatform.resolve("Linux", "6.8.0", "aarch64"));
    }

    @Test
    void desktopKernelWithAndroidInItsSuffixDoesNotBecomeAnAndroidRuntime() {
        assertEquals(MCEFPlatform.LINUX_ARM64,
                MCEFPlatform.resolve("Linux", "6.8.0-android-lab", "aarch64"));
        assertEquals(MCEFPlatform.LINUX_AMD64,
                MCEFPlatform.resolve("Linux", "6.8.0-android-lab", "x86_64"));
    }

    @Test
    void preservesWindowsAndMacOsPlatformDetection() {
        assertEquals(MCEFPlatform.WINDOWS_AMD64,
                MCEFPlatform.resolve("Windows 11", "10.0", "amd64"));
        assertEquals(MCEFPlatform.MACOS_ARM64,
                MCEFPlatform.resolve("Mac OS X", "14.5", "aarch64"));
    }

    @Test
    void rejectsUnknownAndroidArchitectureInsteadOfFallingBackToLinux() {
        assertThrows(IllegalStateException.class,
                () -> MCEFPlatform.resolve("Linux", "Android-15", "riscv64"));
    }
}
