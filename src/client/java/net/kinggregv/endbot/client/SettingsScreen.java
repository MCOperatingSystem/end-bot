/*
 * End Bot - loots the elytras of the End with an elytra bot.
 * Copyright (C) 2026 Kinggregv2
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */
package net.kinggregv.endbot.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.StringWidget;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** End Bot's settings (Mod Menu button or /endbot): start/stop, flying height, start over. */
public final class SettingsScreen extends Screen {
	private final Screen parent;
	private EditBox low;
	private EditBox high;

	public SettingsScreen(Screen parent) {
		super(Component.literal("End Bot"));
		this.parent = parent;
	}

	@Override
	protected void init() {
		Minecraft mc = Minecraft.getInstance();
		int x = width / 2 - 150;
		int y = 30;
		addRenderableWidget(new StringWidget(x, y, 300, 12, Component.literal("End Bot"), font));
		y += 16;
		for (String line : wrap(EndBotClient.statusLine(mc), 300)) {
			addRenderableWidget(new StringWidget(x, y, 300, 10, Component.literal(line), font));
			y += 11;
		}
		y += 8;
		boolean inWorld = mc.player != null;
		Button run = Button.builder(Component.literal(EndBotClient.isRunning() ? "Stop the bot" : "Start the bot"), b -> {
			saveFields();
			Compat.setScreen(mc, null);
			EndBotClient.toggle(mc);
		}).bounds(x, y, 300, 20).build();
		run.active = inWorld;
		addRenderableWidget(run);
		y += 30;

		addRenderableWidget(new StringWidget(x, y + 5, 190, 10, Component.literal("Climb with rockets below height"), font));
		low = new EditBox(font, x + 230, y, 70, 20, Component.literal("low"));
		low.setValue(Integer.toString(Config.get().cruiseLow));
		addRenderableWidget(low);
		y += 24;
		addRenderableWidget(new StringWidget(x, y + 5, 190, 10, Component.literal("Glide down from height"), font));
		high = new EditBox(font, x + 230, y, 70, 20, Component.literal("high"));
		high.setValue(Integer.toString(Config.get().cruiseHigh));
		addRenderableWidget(high);
		y += 30;

		Button reset = Button.builder(Component.literal("Start over in this world"), b -> {
			EndBotClient.resetProgress(mc);
			Compat.setScreen(mc, new SettingsScreen(parent));
		}).bounds(x, y, 300, 20).build();
		reset.active = inWorld;
		addRenderableWidget(reset);
		y += 30;
		addRenderableWidget(Button.builder(Component.literal("Done"), b -> onClose()).bounds(x, y, 300, 20).build());
	}

	private java.util.List<String> wrap(String text, int width) {
		java.util.List<String> lines = new java.util.ArrayList<>();
		StringBuilder line = new StringBuilder();
		for (String word : text.split(" ")) {
			String next = line.isEmpty() ? word : line + " " + word;
			if (font.width(next) > width && !line.isEmpty()) {
				lines.add(line.toString());
				line = new StringBuilder(word);
			} else {
				line = new StringBuilder(next);
			}
		}
		if (!line.isEmpty()) lines.add(line.toString());
		return lines;
	}

	private void saveFields() {
		Config c = Config.get();
		try {
			c.cruiseLow = Integer.parseInt(low.getValue().trim());
		} catch (NumberFormatException ignored) {
		}
		try {
			c.cruiseHigh = Integer.parseInt(high.getValue().trim());
		} catch (NumberFormatException ignored) {
		}
		c.save();
	}

	@Override
	public void onClose() {
		saveFields();
		Compat.setScreen(Minecraft.getInstance(), parent);
	}
}
