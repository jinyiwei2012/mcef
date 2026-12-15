package com.cinemamod.mcef.android;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

import static org.junit.jupiter.api.Assertions.*;

class FCLHostBridgeTest {
    @Test
    void unpublishedHostIsAnAllZeroSnapshot() {
        FCLHostBridge.Snapshot snapshot = FCLHostBridge.decode(new long[4]);
        assertFalse(snapshot.published());
        assertFalse(snapshot.windowAttached());
        assertFalse(snapshot.browserAdvertised());
        assertFalse(snapshot.framesAdvertised());
    }

    @Test
    void lifecycleTransportDoesNotAdvertiseABrowserOrFrameProducer() {
        FCLHostBridge.Snapshot snapshot = FCLHostBridge.decode(new long[]{1, 1, 0, 0});
        assertTrue(snapshot.published());
        assertFalse(snapshot.windowAttached());
        assertFalse(snapshot.browserAdvertised());
        assertFalse(snapshot.framesAdvertised());
    }

    @Test
    void activeAndPausedWindowsBothRetainTheirEpoch() {
        for (int state : new int[]{FCLHostBridge.WINDOW_ACTIVE, FCLHostBridge.WINDOW_PAUSED}) {
            FCLHostBridge.Snapshot snapshot = FCLHostBridge.decode(new long[]{1, 1, 42, state});
            assertTrue(snapshot.windowAttached());
            assertEquals(42, snapshot.windowEpoch());
            assertEquals(state, snapshot.windowState());
            assertFalse(snapshot.browserAdvertised());
            assertFalse(snapshot.framesAdvertised());
        }
    }

    @Test
    void detachedWindowMayRetainTheLastEpochButIsNotAttached() {
        FCLHostBridge.Snapshot snapshot = FCLHostBridge.decode(new long[]{1, 1, 42, 0});
        assertTrue(snapshot.published());
        assertEquals(42, snapshot.windowEpoch());
        assertFalse(snapshot.windowAttached());
    }

    @Test
    void decodingCopiesValuesInsteadOfRetainingTheNativeArray() {
        long[] raw = {1, 1, 42, 1};
        FCLHostBridge.Snapshot snapshot = FCLHostBridge.decode(raw);
        raw[1] = 7;
        raw[2] = 99;
        raw[3] = 0;
        assertEquals(42, snapshot.windowEpoch());
        assertEquals(FCLHostBridge.WINDOW_ACTIVE, snapshot.windowState());
        assertFalse(snapshot.browserAdvertised());
        assertFalse(snapshot.framesAdvertised());
    }

    @Test
    void rejectsMalformedShapesAndUnsupportedProtocols() {
        assertThrows(IllegalArgumentException.class, () -> FCLHostBridge.decode(null));
        assertThrows(IllegalArgumentException.class, () -> FCLHostBridge.decode(new long[3]));
        assertThrows(IllegalArgumentException.class, () -> FCLHostBridge.decode(new long[5]));
        assertThrows(IllegalArgumentException.class, () -> FCLHostBridge.decode(new long[]{2, 1, 1, 1}));
        assertThrows(IllegalArgumentException.class, () -> FCLHostBridge.decode(new long[]{-1, 1, 1, 1}));
        assertThrows(IllegalArgumentException.class,
                () -> FCLHostBridge.decode(new long[]{(1L << 32) + 1, 1, 1, 1}));
    }

    @Test
    void rejectsUnpublishedHostWithAnyPayload() {
        assertThrows(IllegalArgumentException.class, () -> FCLHostBridge.decode(new long[]{0, 1, 0, 0}));
        assertThrows(IllegalArgumentException.class, () -> FCLHostBridge.decode(new long[]{0, 0, 1, 0}));
        assertThrows(IllegalArgumentException.class, () -> FCLHostBridge.decode(new long[]{0, 0, 1, 1}));
    }

    @Test
    void rejectsUnknownOrInconsistentWindowStates() {
        assertThrows(IllegalArgumentException.class, () -> FCLHostBridge.decode(new long[]{1, 1, 1, -1}));
        assertThrows(IllegalArgumentException.class, () -> FCLHostBridge.decode(new long[]{1, 1, 1, 3}));
        assertThrows(IllegalArgumentException.class,
                () -> FCLHostBridge.decode(new long[]{1, 1, 1, (1L << 32) + 1}));
        assertThrows(IllegalArgumentException.class, () -> FCLHostBridge.decode(new long[]{1, 1, -1, 0}));
        assertThrows(IllegalArgumentException.class, () -> FCLHostBridge.decode(new long[]{1, 1, 0, 1}));
        assertThrows(IllegalArgumentException.class, () -> FCLHostBridge.decode(new long[]{1, 1, 0, 2}));
    }

    @Test
    void rejectsUnknownCapabilitiesOrMissingTransport() {
        assertThrows(IllegalArgumentException.class, () -> FCLHostBridge.decode(new long[]{1, 0, 1, 1}));
        assertThrows(IllegalArgumentException.class, () -> FCLHostBridge.decode(new long[]{1, 8, 0, 0}));
        assertThrows(IllegalArgumentException.class, () -> FCLHostBridge.decode(new long[]{1, -1, 0, 0}));
        assertThrows(IllegalArgumentException.class, () -> FCLHostBridge.decode(new long[]{1, 4, 0, 0}));
    }

    @Test
    void frameCapabilityRequiresABrowserCapability() {
        assertThrows(IllegalArgumentException.class, () -> FCLHostBridge.decode(new long[]{1, 5, 1, 1}));
        // Only tests the protocol's future reserved flags; current FCL native code publishes caps=1.
        FCLHostBridge.Snapshot futureHost = FCLHostBridge.decode(new long[]{1, 7, 1, 1});
        assertTrue(futureHost.browserAdvertised());
        assertTrue(futureHost.framesAdvertised());
    }

    @Test
    void publicValueConstructorEnforcesTheSameInvariants() {
        assertThrows(IllegalArgumentException.class, () -> new FCLHostBridge.Snapshot(2, 1, 1, 1));
        assertThrows(IllegalArgumentException.class, () -> new FCLHostBridge.Snapshot(0, 1, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> new FCLHostBridge.Snapshot(1, 5, 1, 1));
        assertThrows(IllegalArgumentException.class, () -> new FCLHostBridge.Snapshot(1, 1, -1, 0));
    }

    @Test
    void nonPositiveEpochCannotCauseANativeCall() {
        assertFalse(FCLHostBridge.isCurrentEpoch(0));
        assertFalse(FCLHostBridge.isCurrentEpoch(-1));
        assertFalse(FCLHostBridge.isCurrentEpoch(Long.MIN_VALUE));
    }

    @Test
    void nativeDescriptorsMatchTheFclTransportContract() throws Exception {
        Method snapshot = FCLHostBridge.class.getDeclaredMethod("nativeSnapshot");
        assertEquals(long[].class, snapshot.getReturnType());
        assertTrue(Modifier.isStatic(snapshot.getModifiers()));
        assertTrue(Modifier.isNative(snapshot.getModifiers()));
        Method validate = FCLHostBridge.class.getDeclaredMethod("nativeIsCurrentEpoch", long.class);
        assertEquals(boolean.class, validate.getReturnType());
        assertTrue(Modifier.isStatic(validate.getModifiers()));
        assertTrue(Modifier.isNative(validate.getModifiers()));
    }
}
