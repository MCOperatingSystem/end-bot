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
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import java.util.stream.Stream;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemContainerContents;

/** Calls that moved between Minecraft versions. */
final class Compat {
	private Compat() {}

	static Screen screen(Minecraft mc) {
		//? if >=26.2 {
		return mc.gui.screen();
		//?} else {
		/*return mc.screen;
		*///?}
	}

	static void setScreen(Minecraft mc, Screen screen) {
		//? if >=26.2 {
		mc.gui.setScreen(screen);
		//?} else {
		/*mc.setScreen(screen);
		*///?}
	}

	/** A line above the hotbar. */
	static void overlay(LocalPlayer p, String text) {
		//? if >=26.1 {
		p.sendOverlayMessage(Component.literal(text));
		//?} else {
		/*p.displayClientMessage(Component.literal(text), true);
		*///?}
	}

	/** A line in chat, only for this player. */
	static void chat(LocalPlayer p, String text) {
		Component c = Component.literal("[End Bot] ").append(Component.literal(text));
		//? if >=26.1 {
		p.sendSystemMessage(c);
		//?} else {
		/*p.displayClientMessage(c, false);
		*///?}
	}

	static void swing(LocalPlayer p) {
		//? if >=26.3 {
		p.swing(InteractionHand.MAIN_HAND, net.minecraft.world.item.component.SwingAnimation.DEFAULT, false);
		//?} else {
		/*p.swing(InteractionHand.MAIN_HAND);
		*///?}
	}

	static void click(Minecraft mc, int slot, int button, Inv.Act act) {
		LocalPlayer p = mc.player;
		//? if >=26.1 {
		mc.gameMode.handleContainerInput(p.containerMenu.containerId, slot, button, net.minecraft.world.inventory.ContainerInput.valueOf(act.name()), p);
		//?} else {
		/*mc.gameMode.handleInventoryMouseClick(p.containerMenu.containerId, slot, button, net.minecraft.world.inventory.ClickType.valueOf(act.name()), p);
		*///?}
	}

	static boolean isEnderman(net.minecraft.world.entity.Entity e) {
		//? if >=26.3 {
		return e instanceof net.minecraft.world.entity.monster.Enderman;
		//?} else {
		/*return e instanceof net.minecraft.world.entity.monster.EnderMan;
		*///?}
	}

	/** Angry endermen shake and have their mouth open; the client knows that flag. */
	static boolean endermanAngry(net.minecraft.world.entity.Entity e) {
		//? if >=26.3 {
		return e instanceof net.minecraft.world.entity.monster.Enderman m && m.isCreepy();
		//?} else {
		/*return e instanceof net.minecraft.world.entity.monster.EnderMan m && m.isCreepy();
		*///?}
	}

	/** What's inside a shulker box item. */
	static Stream<ItemStack> contents(ItemContainerContents c) {
		//? if >=26.1 {
		return c.nonEmptyItemCopyStream();
		//?} else {
		/*return c.nonEmptyStream();
		*///?}
	}

	static int selected(LocalPlayer p) {
		return p.getInventory().getSelectedSlot();
	}

	static void select(LocalPlayer p, int slot) {
		p.getInventory().setSelectedSlot(slot);
	}
}
