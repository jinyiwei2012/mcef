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
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

import java.nio.file.Path;
import java.util.List;

public final class MCEFInitializationErrorScreen extends Screen {
    private static final Component TITLE = Component.translatable("mcef.error.title");
    private static final int MAX_ERROR_LINES = 4;
    private static final int MAX_LOG_HINT_LINES = 2;
    private final Screen previousScreen;

    public MCEFInitializationErrorScreen(Screen previousScreen) {
        super(TITLE);
        this.previousScreen = previousScreen;
    }

    @Override
    protected void init() {
        int buttonWidth = 180;
        int left = width / 2 - buttonWidth / 2;
        int detailBottom = height / 2 - 8 + detailLineCount() * font.lineHeight;
        int top = Math.max(height / 2 + 12, detailBottom + 12);

        addRenderableWidget(Button.builder(Component.translatable("mcef.error.button.logs"), button -> openLogs())
                .bounds(left, top, buttonWidth, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("mcef.error.button.back"),
                        button -> returnToPreviousScreen())
                .bounds(left, top + 24, buttonWidth, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("mcef.error.button.quit"),
                        button -> Minecraft.getInstance().stop())
                .bounds(left, top + 48, buttonWidth, 20).build());
    }

    private int detailLineCount() {
        return getErrorLines().size() + getLogLines().size();
    }

    private Path logsDirectory() {
        return Minecraft.getInstance().gameDirectory.toPath().resolve("logs");
    }

    private void openLogs() {
        Util.getPlatform().openFile(logsDirectory().toFile());
    }

    private void returnToPreviousScreen() {
        MCEFBootstrap.markErrorScreenDismissed();
        if (previousScreen != null) {
            Minecraft.getInstance().setScreen(previousScreen);
        } else {
            Minecraft.getInstance().setScreen(null);
        }
    }

    private List<FormattedCharSequence> getErrorLines() {
        String error = MCEF.getInitializationError();
        if (error == null || error.isBlank()) {
            return List.of();
        }
        int budget = Math.min(MAX_ERROR_LINES, detailLineBudget());
        if (budget <= 0) {
            return List.of();
        }
        return font.split(Component.literal(error), maxDetailWidth()).stream()
                .limit(budget)
                .toList();
    }

    private List<FormattedCharSequence> getLogLines() {
        int budget = detailLineBudget() - getErrorLines().size();
        if (budget <= 0) {
            return List.of();
        }
        Component hint = Component.translatable("mcef.error.logs_hint", logsDirectory().toString());
        return font.split(hint, maxDetailWidth()).stream()
                .limit(Math.min(MAX_LOG_HINT_LINES, budget))
                .toList();
    }

    /**
     * Number of detail lines that fit before the three 20px buttons (plus their gaps and a small
     * bottom margin) would leave the screen. Small scaled GUI heights must not push buttons off.
     */
    private int detailLineBudget() {
        int available = height / 2 - 76;
        return Math.max(0, available / Math.max(1, font.lineHeight));
    }

    private int maxDetailWidth() {
        return Math.max(120, Math.min(300, width - 24));
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderBackground(graphics);
        int center = width / 2;
        graphics.drawCenteredString(font, title, center, height / 2 - 62, 0xFFFFFF);
        graphics.drawCenteredString(font, Component.translatable("mcef.error.message"), center,
                height / 2 - 40, 0xE0E0E0);
        graphics.drawCenteredString(font, Component.translatable("mcef.error.continue"), center,
                height / 2 - 26, 0xE0E0E0);
        int detailY = height / 2 - 8;
        for (FormattedCharSequence line : getErrorLines()) {
            graphics.drawCenteredString(font, line, center, detailY, 0xFFAAAA);
            detailY += font.lineHeight;
        }
        for (FormattedCharSequence line : getLogLines()) {
            graphics.drawCenteredString(font, line, center, detailY, 0xFFAAAA);
            detailY += font.lineHeight;
        }
        super.render(graphics, mouseX, mouseY, partialTick);
    }

    @Override
    public boolean shouldCloseOnEsc() {
        return true;
    }

    @Override
    public void onClose() {
        returnToPreviousScreen();
    }

    @Override
    public boolean isPauseScreen() {
        return true;
    }
}
