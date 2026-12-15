package com.cinemamod.mcef;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MCEFCefConfigTest {
    @TempDir
    Path tempDirectory;

    @Test
    void includesDefaultSwitchesAndOptionalGpuSwitch() {
        assertEquals(List.of(
                        "--autoplay-policy=no-user-gesture-required",
                        "--disable-web-security",
                        "--enable-widevine-cdm"),
                MCEFCefConfig.switches(false));
        assertEquals(List.of(
                        "--autoplay-policy=no-user-gesture-required",
                        "--disable-web-security",
                        "--enable-widevine-cdm",
                        "--disable-gpu"),
                MCEFCefConfig.switches(true));
    }

    @Test
    void resolvesAbsoluteCachePathOnlyWhenCacheIsEnabled() {
        assertNull(MCEFCefConfig.cachePath(false, tempDirectory));
        String path = MCEFCefConfig.cachePath(true, tempDirectory);
        assertNotNull(path);
        assertTrue(Path.of(path).isAbsolute());
    }

    @Test
    void usesCustomUserAgentOrProductFallback() {
        MCEFCefConfig.UserAgent custom = MCEFCefConfig.userAgent("MyAgent/1");
        assertEquals("MyAgent/1", custom.value());
        assertNull(custom.product());

        MCEFCefConfig.UserAgent fallback = MCEFCefConfig.userAgent(null);
        assertNull(fallback.value());
        assertEquals("MCEF/2", fallback.product());
    }
}
