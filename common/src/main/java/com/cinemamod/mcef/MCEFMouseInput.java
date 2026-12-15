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

import org.cef.event.CefMouseEvent;

import static org.lwjgl.glfw.GLFW.GLFW_MOUSE_BUTTON_MIDDLE;
import static org.lwjgl.glfw.GLFW.GLFW_MOUSE_BUTTON_RIGHT;

/** Pure translation helpers for Minecraft/GLFW mouse input to CEF mouse events. */
final class MCEFMouseInput {
    /** Number of lines scrolled per wheel notch on platforms without smooth scrolling. */
    static final double WHEEL_SCROLL_MULTIPLIER = 3;

    private MCEFMouseInput() {
    }

    /**
     * Minecraft reports right-click as button 1 and middle-click as 2, while CEF expects
     * 0 = left, 1 = middle, 2 = right.
     */
    static int cefButton(int minecraftButton) {
        if (minecraftButton == GLFW_MOUSE_BUTTON_RIGHT) {
            return 2;
        }
        if (minecraftButton == GLFW_MOUSE_BUTTON_MIDDLE) {
            return 1;
        }
        return minecraftButton;
    }

    static int buttonMask(int cefButton) {
        return switch (cefButton) {
            case 0 -> CefMouseEvent.BUTTON1_MASK;
            case 1 -> CefMouseEvent.BUTTON2_MASK;
            case 2 -> CefMouseEvent.BUTTON3_MASK;
            default -> 0;
        };
    }

    static int press(int btnMask, int cefButton) {
        return btnMask | buttonMask(cefButton);
    }

    static int release(int btnMask, int cefButton) {
        return btnMask & ~buttonMask(cefButton);
    }

    /**
     * macOS keeps the raw smooth-scroll delta; other platforms round to whole notches and apply
     * the same multiplier as Chromium with smooth scrolling disabled.
     */
    static double adjustWheelAmount(double amount, boolean macOS) {
        if (macOS) {
            return amount;
        }
        double rounded = amount < 0 ? Math.floor(amount) : Math.ceil(amount);
        return rounded * WHEEL_SCROLL_MULTIPLIER;
    }
}
