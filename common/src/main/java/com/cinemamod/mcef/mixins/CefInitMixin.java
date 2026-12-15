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

package com.cinemamod.mcef.mixins;

import com.cinemamod.mcef.MCEF;
import com.cinemamod.mcef.internal.MCEFBootstrap;
import com.cinemamod.mcef.MCEFLifecycle;
import com.cinemamod.mcef.internal.MCEFDownloaderMenu;
import com.cinemamod.mcef.internal.MCEFInitializationErrorScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.ReceivingLevelScreen;
import net.minecraft.client.gui.screens.Screen;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Minecraft.class)
public abstract class CefInitMixin {
    @Shadow
    public abstract void setScreen(@Nullable Screen guiScreen);

    @Unique
    private MCEFDownloaderMenu mcefInitMenu;

    @Inject(at = @At("HEAD"), method = "setScreen", cancellable = true)
    private void mcef$guardScreen(@Nullable Screen guiScreen, CallbackInfo ci) {
        if (guiScreen instanceof MCEFDownloaderMenu || guiScreen instanceof MCEFInitializationErrorScreen) {
            return;
        }

        // Connection/level-receiving screens own packet and loading state; replacing them while the
        // error is pending can stall QuickPlay. Let them finish, then show the error on the next
        // ordinary screen transition (for example setScreen(null) when the world appears).
        boolean allowDuringFailure = guiScreen instanceof ConnectScreen
                || guiScreen instanceof ReceivingLevelScreen;
        MCEFLifecycle.State state = MCEF.getLifecycleState();
        switch (MCEFBootstrap.screenAction(state, MCEFBootstrap.isErrorScreenDismissed(), allowDuringFailure)) {
            case ALLOW -> {
            }
            case SHOW_ERROR -> {
                setScreen(new MCEFInitializationErrorScreen(guiScreen));
                ci.cancel();
            }
            case SHOW_PREPARING -> {
                if (mcefInitMenu == null) {
                    mcefInitMenu = new MCEFDownloaderMenu(guiScreen);
                }
                setScreen(mcefInitMenu);
                ci.cancel();
            }
        }
    }
}
