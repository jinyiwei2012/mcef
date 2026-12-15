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

import static org.lwjgl.glfw.GLFW.GLFW_KEY_0;
import static org.lwjgl.glfw.GLFW.GLFW_KEY_EQUAL;
import static org.lwjgl.glfw.GLFW.GLFW_KEY_LEFT;
import static org.lwjgl.glfw.GLFW.GLFW_KEY_MINUS;
import static org.lwjgl.glfw.GLFW.GLFW_KEY_R;
import static org.lwjgl.glfw.GLFW.GLFW_KEY_RIGHT;
import static org.lwjgl.glfw.GLFW.GLFW_MOD_ALT;
import static org.lwjgl.glfw.GLFW.GLFW_MOD_CONTROL;

/** Single source of truth for the browser-control keyboard shortcuts. */
final class MCEFShortcuts {
    enum Action {
        RELOAD,
        ZOOM_IN,
        ZOOM_OUT,
        ZOOM_RESET,
        BACK,
        FORWARD
    }

    private MCEFShortcuts() {
    }

    static Action actionFor(int keyCode, int modifiers) {
        if (modifiers == GLFW_MOD_CONTROL) {
            return switch (keyCode) {
                case GLFW_KEY_R -> Action.RELOAD;
                case GLFW_KEY_EQUAL -> Action.ZOOM_IN;
                case GLFW_KEY_MINUS -> Action.ZOOM_OUT;
                case GLFW_KEY_0 -> Action.ZOOM_RESET;
                default -> null;
            };
        }
        if (modifiers == GLFW_MOD_ALT) {
            return switch (keyCode) {
                case GLFW_KEY_LEFT -> Action.BACK;
                case GLFW_KEY_RIGHT -> Action.FORWARD;
                default -> null;
            };
        }
        return null;
    }

    static boolean isShortcut(int keyCode, int modifiers) {
        return actionFor(keyCode, modifiers) != null;
    }

    /**
     * Maps a typed character back to the GLFW key code used by {@link #actionFor(int, int)}.
     * GLFW key codes for printable ASCII keys equal their uppercase character value.
     */
    static int keyCodeForTyped(char typed) {
        char upper = Character.toUpperCase(typed);
        if ((upper >= 'A' && upper <= 'Z') || (upper >= '0' && upper <= '9')) {
            return upper;
        }
        return switch (typed) {
            case '=', '+' -> GLFW_KEY_EQUAL;
            case '-', '_' -> GLFW_KEY_MINUS;
            default -> -1;
        };
    }

    static boolean isTypedShortcut(char typed, int modifiers) {
        int keyCode = keyCodeForTyped(typed);
        return keyCode >= 0 && isShortcut(keyCode, modifiers);
    }
}
