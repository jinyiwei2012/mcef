package com.cinemamod.mcef;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.lwjgl.glfw.GLFW.GLFW_KEY_0;
import static org.lwjgl.glfw.GLFW.GLFW_KEY_5;
import static org.lwjgl.glfw.GLFW.GLFW_KEY_EQUAL;
import static org.lwjgl.glfw.GLFW.GLFW_KEY_LEFT;
import static org.lwjgl.glfw.GLFW.GLFW_KEY_MINUS;
import static org.lwjgl.glfw.GLFW.GLFW_KEY_R;
import static org.lwjgl.glfw.GLFW.GLFW_KEY_RIGHT;
import static org.lwjgl.glfw.GLFW.GLFW_MOD_ALT;
import static org.lwjgl.glfw.GLFW.GLFW_MOD_CONTROL;
import static org.lwjgl.glfw.GLFW.GLFW_MOD_SHIFT;

class MCEFShortcutsTest {
    @Test
    void mapsEachBrowserControlShortcut() {
        assertEquals(MCEFShortcuts.Action.RELOAD, MCEFShortcuts.actionFor(GLFW_KEY_R, GLFW_MOD_CONTROL));
        assertEquals(MCEFShortcuts.Action.ZOOM_IN, MCEFShortcuts.actionFor(GLFW_KEY_EQUAL, GLFW_MOD_CONTROL));
        assertEquals(MCEFShortcuts.Action.ZOOM_OUT, MCEFShortcuts.actionFor(GLFW_KEY_MINUS, GLFW_MOD_CONTROL));
        assertEquals(MCEFShortcuts.Action.ZOOM_RESET, MCEFShortcuts.actionFor(GLFW_KEY_0, GLFW_MOD_CONTROL));
        assertEquals(MCEFShortcuts.Action.BACK, MCEFShortcuts.actionFor(GLFW_KEY_LEFT, GLFW_MOD_ALT));
        assertEquals(MCEFShortcuts.Action.FORWARD, MCEFShortcuts.actionFor(GLFW_KEY_RIGHT, GLFW_MOD_ALT));
    }

    @Test
    void ignoresOtherModifierAndKeyCombinations() {
        assertNull(MCEFShortcuts.actionFor(GLFW_KEY_R, 0));
        assertNull(MCEFShortcuts.actionFor(GLFW_KEY_R, GLFW_MOD_SHIFT));
        assertNull(MCEFShortcuts.actionFor(GLFW_KEY_R, GLFW_MOD_CONTROL | GLFW_MOD_SHIFT));
        assertNull(MCEFShortcuts.actionFor(GLFW_KEY_LEFT, GLFW_MOD_CONTROL));
        assertNull(MCEFShortcuts.actionFor(GLFW_KEY_EQUAL, GLFW_MOD_ALT));
        assertFalse(MCEFShortcuts.isShortcut(GLFW_KEY_5, GLFW_MOD_CONTROL));
    }

    @Test
    void mapsTypedCharactersToTheirGlfwKeyCodes() {
        assertEquals(GLFW_KEY_R, MCEFShortcuts.keyCodeForTyped('r'));
        assertEquals(GLFW_KEY_R, MCEFShortcuts.keyCodeForTyped('R'));
        assertEquals(GLFW_KEY_EQUAL, MCEFShortcuts.keyCodeForTyped('='));
        assertEquals(GLFW_KEY_EQUAL, MCEFShortcuts.keyCodeForTyped('+'));
        assertEquals(GLFW_KEY_MINUS, MCEFShortcuts.keyCodeForTyped('-'));
        assertEquals(GLFW_KEY_MINUS, MCEFShortcuts.keyCodeForTyped('_'));
        assertEquals(GLFW_KEY_0, MCEFShortcuts.keyCodeForTyped('0'));
        assertEquals(GLFW_KEY_5, MCEFShortcuts.keyCodeForTyped('5'));
        assertEquals(-1, MCEFShortcuts.keyCodeForTyped('!'));
        assertEquals(-1, MCEFShortcuts.keyCodeForTyped('\u0000'));
    }

    @Test
    void recognisesTypedShortcutCharacters() {
        assertTrue(MCEFShortcuts.isTypedShortcut('r', GLFW_MOD_CONTROL));
        assertTrue(MCEFShortcuts.isTypedShortcut('R', GLFW_MOD_CONTROL));
        assertTrue(MCEFShortcuts.isTypedShortcut('=', GLFW_MOD_CONTROL));
        assertTrue(MCEFShortcuts.isTypedShortcut('-', GLFW_MOD_CONTROL));
        assertTrue(MCEFShortcuts.isTypedShortcut('0', GLFW_MOD_CONTROL));
        assertFalse(MCEFShortcuts.isTypedShortcut('r', 0));
        assertFalse(MCEFShortcuts.isTypedShortcut('r', GLFW_MOD_ALT));
        assertFalse(MCEFShortcuts.isTypedShortcut('x', GLFW_MOD_CONTROL));
    }
}
