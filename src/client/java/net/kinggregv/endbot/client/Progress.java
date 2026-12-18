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
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ServerData;

/**
 * What the bot has done in one world, kept in config/endbot/WORLD.json so it carries on where it
 * stopped: the lane it was flying, where it left that lane, which elytra frames are done.
 */
final class Progress {
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

	/** Distance between the bot's lanes, fixed when the world's route starts. */
	int spacing;
	/** Lanes are squares around this point; the first square is {@link #innerRadius} out. */
	int centerX, centerZ;
	int innerRadius = 1000;
	/** Index of the corner of the route the bot is flying toward. */
	int waypoint;
	/** Where the bot left its lane to loot a ship; it comes back here first. */
	double[] resume;
	/** Elytra item frames by block position: done, or how often getting to them failed. */
	Set<Long> done = new HashSet<>();
	Map<Long, Integer> failed = new HashMap<>();
	int elytras;
	int shipsLooted;
	boolean finished;

	private transient Path file;

	static Progress load(Minecraft mc) {
		Path file = FabricLoader.getInstance().getConfigDir().resolve("endbot").resolve(worldKey(mc) + ".json");
		Progress p = null;
		if (Files.exists(file)) {
			try {
				p = GSON.fromJson(Files.readString(file), Progress.class);
			} catch (Exception e) {
				EndBotClient.LOG.warn("End Bot: couldn't read {}, starting over", file, e);
			}
		}
		if (p == null) p = new Progress();
		if (p.done == null) p.done = new HashSet<>();
		if (p.failed == null) p.failed = new HashMap<>();
		p.file = file;
		return p;
	}

	void save() {
		try {
			Files.createDirectories(file.getParent());
			Files.writeString(file, GSON.toJson(this));
		} catch (IOException e) {
			EndBotClient.LOG.warn("End Bot: couldn't save {}", file, e);
		}
	}

	void reset() {
		Path f = file;
		Progress fresh = new Progress();
		spacing = fresh.spacing;
		centerX = centerZ = 0;
		innerRadius = fresh.innerRadius;
		waypoint = 0;
		resume = null;
		done.clear();
		failed.clear();
		elytras = shipsLooted = 0;
		finished = false;
		file = f;
		save();
	}

	/** Singleplayer world folder name or server address, safe as a file name. */
	static String worldKey(Minecraft mc) {
		String key;
		if (mc.getSingleplayerServer() != null) {
			key = "local-" + mc.getSingleplayerServer().getWorldData().getLevelName();
		} else {
			ServerData server = mc.getCurrentServer();
			key = server != null ? "server-" + server.ip : "unknown";
		}
		return key.replaceAll("[^A-Za-z0-9._-]", "_");
	}
}
