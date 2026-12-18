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

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import java.nio.file.Files;
import java.nio.file.Path;
import net.fabricmc.loader.api.FabricLoader;

/** Settings for every world, in config/endbot.json. */
final class Config {
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	private static Config instance;

	/** The bot climbs with rockets below this height and glides down from {@link #cruiseHigh}. */
	int cruiseLow = 170;
	int cruiseHigh = 220;

	static Config get() {
		if (instance == null) {
			Path file = file();
			try {
				if (Files.exists(file)) instance = GSON.fromJson(Files.readString(file), Config.class);
			} catch (Exception e) {
				EndBotClient.LOG.warn("End Bot: couldn't read {}", file, e);
			}
			if (instance == null) instance = new Config();
			instance.fix();
		}
		return instance;
	}

	void fix() {
		cruiseLow = Math.max(80, Math.min(240, cruiseLow));
		cruiseHigh = Math.max(cruiseLow + 10, Math.min(300, cruiseHigh));
	}

	void save() {
		fix();
		try {
			Files.writeString(file(), GSON.toJson(this));
		} catch (Exception e) {
			EndBotClient.LOG.warn("End Bot: couldn't save settings", e);
		}
	}

	private static Path file() {
		return FabricLoader.getInstance().getConfigDir().resolve("endbot.json");
	}
}
