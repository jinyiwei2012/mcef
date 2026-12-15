package com.cinemamod.mcef;

import org.cef.event.CefMouseEvent;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class MCEFMouseInputTest {
    @Test
    void swapsMinecraftRightAndMiddleButtonsIntoCEFOrder() {
        assertEquals(0, MCEFMouseInput.cefButton(0));
        assertEquals(2, MCEFMouseInput.cefButton(1));
        assertEquals(1, MCEFMouseInput.cefButton(2));
        assertEquals(3, MCEFMouseInput.cefButton(3));
    }

    @Test
    void mapsCefButtonsToMouseMasks() {
        assertEquals(CefMouseEvent.BUTTON1_MASK, MCEFMouseInput.buttonMask(0));
        assertEquals(CefMouseEvent.BUTTON2_MASK, MCEFMouseInput.buttonMask(1));
        assertEquals(CefMouseEvent.BUTTON3_MASK, MCEFMouseInput.buttonMask(2));
        assertEquals(0, MCEFMouseInput.buttonMask(3));
    }

    @Test
    void pressAndReleaseTrackCombinedModifiers() {
        int mask = 0;
        mask = MCEFMouseInput.press(mask, 0);
        mask = MCEFMouseInput.press(mask, 2);
        assertEquals(CefMouseEvent.BUTTON1_MASK | CefMouseEvent.BUTTON3_MASK, mask);
        mask = MCEFMouseInput.release(mask, 1);
        assertEquals(CefMouseEvent.BUTTON1_MASK | CefMouseEvent.BUTTON3_MASK, mask);
        mask = MCEFMouseInput.release(mask, 2);
        assertEquals(CefMouseEvent.BUTTON1_MASK, mask);
        mask = MCEFMouseInput.release(mask, 0);
        assertEquals(0, mask);
    }

    @Test
    void roundsWheelAmountsOnNonMacPlatformsOnly() {
        assertEquals(6.0, MCEFMouseInput.adjustWheelAmount(1.2, false));
        assertEquals(-6.0, MCEFMouseInput.adjustWheelAmount(-1.2, false));
        assertEquals(0.0, MCEFMouseInput.adjustWheelAmount(0.0, false));
        assertEquals(6.0, MCEFMouseInput.adjustWheelAmount(2.0, false));
        assertEquals(1.2, MCEFMouseInput.adjustWheelAmount(1.2, true));
        assertEquals(-1.2, MCEFMouseInput.adjustWheelAmount(-1.2, true));
        assertEquals(2.0, MCEFMouseInput.adjustWheelAmount(2.0, true));
    }
}
