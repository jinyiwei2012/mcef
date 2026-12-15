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

package com.cinemamod.mcef.internal;

import com.cinemamod.mcef.MCEF;
import com.cinemamod.mcef.MCEFLifecycle;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public class MCEFDownloaderMenu extends Screen {
    private static final Component TITLE = Component.translatable("mcef.downloader.title");
    private static final Component PREPARING = Component.translatable("mcef.downloader.preparing");

    private final Screen previousScreen;
    private boolean leaving;

    public MCEFDownloaderMenu(Screen previousScreen) {
        super(TITLE);
        this.previousScreen = previousScreen;
    }

    @Override
    public void tick() {
        if (leaving) {
            return;
        }

        MCEFLifecycle.State state = MCEF.getLifecycleState();
        if (state == MCEFLifecycle.State.READY) {
            MCEF.initialize();
        } else if (state == MCEFLifecycle.State.INITIALIZED) {
            leaveToPreviousScreen();
        } else if (state == MCEFLifecycle.State.FAILED) {
            leaving = true;
            Minecraft.getInstance().setScreen(new MCEFInitializationErrorScreen(previousScreen));
        } else if (state == MCEFLifecycle.State.SHUTTING_DOWN
                || state == MCEFLifecycle.State.TERMINATED) {
            leaveToPreviousScreen();
        }
    }

    private void leaveToPreviousScreen() {
        leaving = true;
        Minecraft.getInstance().setScreen(previousScreen);
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderBackground(graphics);

        double centerX = width / 2d;
        double centerY = height / 2d;
        float progress = Math.max(0.0f, Math.min(1.0f, MCEFDownloadListener.INSTANCE.getProgress()));
        String task = MCEFDownloadListener.INSTANCE.getTask();
        if (task == null || task.isBlank()) {
            task = PREPARING.getString();
        }
        String percentage = Math.round(progress * 100) + "%";

        PoseStack pose = graphics.pose();
        pose.pushPose();
        pose.translate(centerX, centerY - 35, 0);
        graphics.drawCenteredString(font, title, 0, 0, 0xFFFFFF);
        pose.translate(0, font.lineHeight + 12, 0);
        graphics.drawCenteredString(font, task, 0, 0, 0xE0E0E0);
        pose.translate(0, font.lineHeight + 10, 0);

        int barWidth = Math.min(280, Math.max(160, width / 3));
        int barHeight = 12;
        graphics.fill(-barWidth / 2, 0, barWidth / 2, barHeight, 0xFF303030);
        graphics.fill(-barWidth / 2 + 2, 2,
                -barWidth / 2 + 2 + Math.round((barWidth - 4) * progress), barHeight - 2, 0xFFFFFFFF);
        pose.translate(0, barHeight + 8, 0);
        graphics.drawCenteredString(font, percentage, 0, 0, 0xFFFFFF);
        pose.popPose();
    }

    @Override
    public boolean shouldCloseOnEsc() {
        return false;
    }

    @Override
    public boolean isPauseScreen() {
        return true;
    }
}
