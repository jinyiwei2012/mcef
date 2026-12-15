/*
 * MCEF (Minecraft Chromium Embedded Framework)
 * Copyright (C) 2023 CinemaMod Group
 * Licensed under the GNU Lesser General Public License, version 2.1 or later.
 */
package com.cinemamod.mcef.android;

import com.cinemamod.mcef.MCEFPlatform;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Explicit access to the matching FCL host's native lifecycle snapshot.
 *
 * <p>This is not a browser backend. Probing it does not initialize CEF, mark MCEF ready, or
 * bypass the Android desktop-JCEF guard. The current host advertises lifecycle metadata only.
 * No Android objects, Java references, VM pointers or frame buffers cross this interface.
 */
public final class FCLHostBridge {
    public static final int PROTOCOL_VERSION = 1;
    public static final long CAP_LIFECYCLE = 1;
    public static final long CAP_BROWSER = 2;
    public static final long CAP_BGRA_FRAMES = 4;
    public static final int WINDOW_NONE = 0;
    public static final int WINDOW_ACTIVE = 1;
    public static final int WINDOW_PAUSED = 2;

    private static boolean libraryLoaded;

    private FCLHostBridge() {
    }

    /** Reads a copied native snapshot. This is opt-in; desktop startup never calls it. */
    public static Snapshot probe() {
        ensureLibraryLoaded();
        try {
            return decode(nativeSnapshot());
        } catch (LinkageError error) {
            throw unavailable(error);
        }
    }

    /**
     * Checks whether a published window epoch still exists. A paused window is still current.
     * This is a point-in-time check, not permission to render or proof of a browser engine.
     */
    public static boolean isCurrentEpoch(long epoch) {
        if (epoch <= 0) {
            return false;
        }
        ensureLibraryLoaded();
        try {
            return nativeIsCurrentEpoch(epoch);
        } catch (LinkageError error) {
            throw unavailable(error);
        }
    }

    private static synchronized void ensureLibraryLoaded() {
        if (libraryLoaded) {
            return;
        }
        if (!MCEFPlatform.getPlatform().isAndroid()) {
            throw new UnsupportedOperationException("The FCL lifecycle bridge is only available on Android");
        }
        String nativeDirectory = System.getenv("FCL_NATIVEDIR");
        if (nativeDirectory == null || nativeDirectory.isBlank()) {
            throw new IllegalStateException("FCL_NATIVEDIR is missing; a matching FCL host is required");
        }
        Path directory = Path.of(nativeDirectory);
        if (!directory.isAbsolute()) {
            throw new IllegalStateException("FCL_NATIVEDIR must be an absolute launcher-native directory");
        }
        Path library = directory.normalize().resolve("libfcl.so");
        if (!Files.isRegularFile(library)) {
            throw new IllegalStateException("The FCL host native library is not available at " + library);
        }
        try {
            System.load(library.toString());
            libraryLoaded = true;
        } catch (LinkageError error) {
            throw unavailable(error);
        }
    }

    private static IllegalStateException unavailable(LinkageError error) {
        return new IllegalStateException(
                "A matching FCL host with the MCEF lifecycle bridge is required; "
                        + "this does not provide an Android browser engine", error);
    }

    static Snapshot decode(long[] values) {
        if (values == null || values.length != 4) {
            throw new IllegalArgumentException("FCL lifecycle snapshot must contain exactly four words");
        }
        if (values[0] != 0 && values[0] != PROTOCOL_VERSION) {
            throw new IllegalArgumentException("Unsupported FCL lifecycle protocol: " + values[0]);
        }
        if (values[3] < WINDOW_NONE || values[3] > WINDOW_PAUSED) {
            throw new IllegalArgumentException("Unknown FCL window state: " + values[3]);
        }
        return new Snapshot((int) values[0], values[1], values[2], (int) values[3]);
    }

    /** Values are copied, not retained in the native array or tied to a Java object in ART. */
    public record Snapshot(int protocolVersion, long capabilities, long windowEpoch, int windowState) {
        public Snapshot {
            if (protocolVersion != 0 && protocolVersion != PROTOCOL_VERSION) {
                throw new IllegalArgumentException("Unsupported FCL lifecycle protocol: " + protocolVersion);
            }
            if (windowEpoch < 0 || windowState < WINDOW_NONE || windowState > WINDOW_PAUSED) {
                throw new IllegalArgumentException("Invalid FCL lifecycle epoch or state");
            }
            long knownCapabilities = CAP_LIFECYCLE | CAP_BROWSER | CAP_BGRA_FRAMES;
            if ((capabilities & ~knownCapabilities) != 0) {
                throw new IllegalArgumentException("Unknown FCL lifecycle capabilities: " + capabilities);
            }
            if (protocolVersion == 0) {
                if (capabilities != 0 || windowEpoch != 0 || windowState != WINDOW_NONE) {
                    throw new IllegalArgumentException("An unpublished FCL host must return an all-zero snapshot");
                }
            } else if ((capabilities & CAP_LIFECYCLE) == 0) {
                throw new IllegalArgumentException("A published FCL host must advertise lifecycle transport");
            }
            if (windowState != WINDOW_NONE && windowEpoch == 0) {
                throw new IllegalArgumentException("An attached FCL window needs a positive epoch");
            }
            if ((capabilities & CAP_BGRA_FRAMES) != 0 && (capabilities & CAP_BROWSER) == 0) {
                throw new IllegalArgumentException("Frame capability requires a browser backend");
            }
        }

        public boolean published() {
            return protocolVersion == PROTOCOL_VERSION;
        }

        public boolean windowAttached() {
            return windowState != WINDOW_NONE;
        }

        public boolean browserAdvertised() {
            return (capabilities & CAP_BROWSER) != 0;
        }

        public boolean framesAdvertised() {
            return (capabilities & CAP_BGRA_FRAMES) != 0;
        }
    }

    private static native long[] nativeSnapshot();
    private static native boolean nativeIsCurrentEpoch(long epoch);
}
