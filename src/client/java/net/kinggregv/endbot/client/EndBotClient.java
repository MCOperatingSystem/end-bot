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

//? if >=26.1 {
import static net.fabricmc.fabric.api.client.command.v2.ClientCommands.literal;
//?} else {
/*import static net.fabricmc.fabric.api.client.command.v2.ClientCommandManager.literal;
*///?}

import com.mojang.blaze3d.platform.InputConstants;
import java.util.HashSet;
import java.util.Set;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
//? if >=26.1 {
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
//?} else {
/*import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
*///?}
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class EndBotClient implements ClientModInitializer {
	public static final Logger LOG = LoggerFactory.getLogger("endbot");
	private static Bot bot;
	/** What the player carried when starting: the bot never throws these away. */
	static final Set<Item> startItems = new HashSet<>();
	private static boolean openSettings;

	@Override
	public void onInitializeClient() {
		KeyMapping.Category category = KeyMapping.Category.register(Identifier.fromNamespaceAndPath("endbot", "main"));
		KeyMapping toggle = register(new KeyMapping("key.endbot.toggle", InputConstants.KEY_O, category));

		ClientTickEvents.START_CLIENT_TICK.register(mc -> {
			while (toggle.consumeClick()) toggle(mc);
			if (openSettings) {
				openSettings = false;
				Compat.setScreen(mc, new SettingsScreen(null));
			}
			if (bot != null) bot.tick();
		});
		ClientPlayConnectionEvents.DISCONNECT.register((handler, mc) -> {
			if (bot != null && bot.running) {
				bot.running = false;
				if (bot.prog != null) bot.prog.save();
			}
		});

		ClientCommandRegistrationCallback.EVENT.register((dispatcher, buildContext) -> dispatcher.register(
				literal("endbot")
						.executes(c -> {
							openSettings = true;
							return 1;
						})
						.then(literal("start").executes(c -> {
							Minecraft mc = Minecraft.getInstance();
							if (!isRunning()) toggle(mc);
							return 1;
						}))
						.then(literal("stop").executes(c -> {
							if (isRunning()) bot.stop("you asked me to.");
							return 1;
						}))
						.then(literal("status").executes(c -> {
							Minecraft mc = Minecraft.getInstance();
							if (mc.player != null) Compat.chat(mc.player, statusLine(mc));
							return 1;
						}))
						.then(literal("reset").executes(c -> {
							Minecraft mc = Minecraft.getInstance();
							resetProgress(mc);
							return 1;
						}))));
	}

	private static KeyMapping register(KeyMapping mapping) {
		//? if >=26.1 {
		return KeyMappingHelper.registerKeyMapping(mapping);
		//?} else {
		/*return KeyBindingHelper.registerKeyBinding(mapping);
		*///?}
	}

	public static boolean isRunning() {
		return bot != null && bot.running;
	}

	public static void toggle(Minecraft mc) {
		if (bot == null) bot = new Bot(mc);
		if (bot.running) {
			bot.stop("you asked me to.");
			return;
		}
		startItems.clear();
		if (mc.player != null) {
			for (int i = 0; i < 36; i++) {
				ItemStack s = mc.player.getInventory().getItem(i);
				if (!s.isEmpty()) startItems.add(s.getItem());
			}
			for (net.minecraft.world.entity.EquipmentSlot e : net.minecraft.world.entity.EquipmentSlot.values()) {
				ItemStack s = mc.player.getItemBySlot(e); // worn armor and the offhand count too
				if (!s.isEmpty()) startItems.add(s.getItem());
			}
		}
		bot.start();
	}

	public static String statusLine(Minecraft mc) {
		if (mc.player == null) return "Not in a world.";
		Progress p = bot != null && bot.prog != null ? bot.prog : Progress.load(mc);
		String state = isRunning() ? "Running: " + bot.status : "Not running.";
		return state + " Looted " + p.shipsLooted + " elytra frames (" + p.elytras + " elytras) in this world, on lane "
				+ (p.waypoint / 5 + 1) + (p.finished ? " (all done)" : "") + ".";
	}

	public static void resetProgress(Minecraft mc) {
		if (mc.player == null) return;
		if (isRunning()) bot.stop("starting over.");
		Progress p = Progress.load(mc);
		p.reset();
		if (bot != null) bot.prog = null;
		Compat.chat(mc.player, "Forgot this world's progress: the next start begins at the first lane.");
	}
}
