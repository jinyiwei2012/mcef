package com.cinemamod.mcef;

import org.junit.jupiter.api.Test;

import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MCEFManifestCodecTest {
    private static final String HASH = "a".repeat(64);
    private static final String COMMIT = "b".repeat(40);

    @Test
    void validatesSharedManifestHeader() {
        Properties manifest = validManifest();
        assertTrue(MCEFManifestCodec.hasValidHeader(manifest, MCEFPlatform.WINDOWS_AMD64, COMMIT, HASH));
        assertTrue(MCEFManifestCodec.hasValidHeader(manifest, MCEFPlatform.WINDOWS_AMD64, COMMIT, null));
        assertFalse(MCEFManifestCodec.hasValidHeader(manifest, MCEFPlatform.LINUX_AMD64, COMMIT, HASH));
        assertFalse(MCEFManifestCodec.hasValidHeader(manifest, MCEFPlatform.WINDOWS_AMD64, COMMIT, "c".repeat(64)));
        assertFalse(MCEFManifestCodec.hasValidHeader(manifest, MCEFPlatform.WINDOWS_AMD64,
                "c".repeat(40), HASH));
        manifest.setProperty("archive.sha256", "not-a-hash");
        assertFalse(MCEFManifestCodec.hasValidHeader(manifest, MCEFPlatform.WINDOWS_AMD64, COMMIT, null));
    }

    @Test
    void requiresExactManifestIndicesWithoutMissingOrExtraEntries() {
        Properties manifest = validManifest();
        assertTrue(MCEFManifestCodec.hasExactManifestIndices(manifest, 1));
        manifest.setProperty("file.count", "2");
        assertFalse(MCEFManifestCodec.hasExactManifestIndices(manifest, 2));
        manifest = validManifest();
        manifest.setProperty("file.1.path", "windows_amd64/extra");
        assertFalse(MCEFManifestCodec.hasExactManifestIndices(manifest, 1));
        manifest = validManifest();
        manifest.setProperty("file.odd", "value");
        assertFalse(MCEFManifestCodec.hasExactManifestIndices(manifest, 1));
    }

    @Test
    void parsesMissingOrMalformedFileCountAsNegative() {
        assertEquals(-1, MCEFManifestCodec.parseFileCount(new Properties()));
        Properties manifest = new Properties();
        manifest.setProperty("file.count", "two");
        assertEquals(-1, MCEFManifestCodec.parseFileCount(manifest));
        manifest.setProperty("file.count", "1");
        assertEquals(1, MCEFManifestCodec.parseFileCount(manifest));
    }

    private static Properties validManifest() {
        Properties manifest = new Properties();
        manifest.setProperty("manifest.version", "1");
        manifest.setProperty("platform", "windows_amd64");
        manifest.setProperty("java-cef.commit", COMMIT);
        manifest.setProperty("archive.sha256", HASH);
        manifest.setProperty("file.count", "1");
        manifest.setProperty("file.0.path", "windows_amd64/jcef.dll");
        manifest.setProperty("file.0.length", "4");
        manifest.setProperty("file.0.sha256", HASH);
        return manifest;
    }
}
