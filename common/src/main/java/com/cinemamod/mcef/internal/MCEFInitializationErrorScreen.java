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
    private static final Component TITLE = Component.literal("MCEF 不可用");
    private final Screen previousScreen;

    public MCEFInitializationErrorScreen(Screen previousScreen) {
        super(TITLE);
        this.previousScreen = previousScreen;
    }

    @Override
    protected void init() {
        int buttonWidth = 180;
        int left = width / 2 - buttonWidth / 2;
        int detailBottom = height / 2 - 8 + getErrorLines().size() * font.lineHeight;
        int top = Math.max(height / 2 + 12, detailBottom + 12);

        addRenderableWidget(Button.builder(Component.literal("查看日志"), button -> openLogs())
                .bounds(left, top, buttonWidth, 20).build());
        addRenderableWidget(Button.builder(Component.literal("返回"), button -> returnToPreviousScreen())
                .bounds(left, top + 24, buttonWidth, 20).build());
        addRenderableWidget(Button.builder(Component.literal("退出游戏"), button -> Minecraft.getInstance().stop())
                .bounds(left, top + 48, buttonWidth, 20).build());
    }

    private void openLogs() {
        Path logs = Minecraft.getInstance().gameDirectory.toPath().resolve("logs");
        Util.getPlatform().openFile(logs.toFile());
    }

    private void returnToPreviousScreen() {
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

        String detail = error.length() > 100 ? error.substring(0, 100) + "..." : error;
        int maxWidth = Math.max(120, Math.min(300, width - 24));
        return font.split(Component.literal(detail), maxWidth).stream().limit(3).toList();
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderBackground(graphics);
        int center = width / 2;
        graphics.drawCenteredString(font, title, center, height / 2 - 62, 0xFFFFFF);
        graphics.drawCenteredString(font, Component.literal("MCEF 初始化失败，相关功能将无法使用。"), center,
                height / 2 - 40, 0xE0E0E0);
        graphics.drawCenteredString(font, Component.literal("你可以返回继续游戏，或关闭游戏。"), center,
                height / 2 - 26, 0xE0E0E0);
        List<FormattedCharSequence> errorLines = getErrorLines();
        for (int i = 0; i < errorLines.size(); i++) {
            graphics.drawCenteredString(font, errorLines.get(i), center,
                    height / 2 - 8 + i * font.lineHeight, 0xFFAAAA);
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
