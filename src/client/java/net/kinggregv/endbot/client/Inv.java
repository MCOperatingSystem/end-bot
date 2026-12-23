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

import java.util.function.Predicate;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.component.DataComponents;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.block.ShulkerBoxBlock;

/** Inventory checks and clicks. Indexes are the player's inventory: 0-8 hotbar, 9-35 the rest. */
final class Inv {
	private Inv() {}

	static final Predicate<ItemStack> ELYTRA = s -> s.is(Items.ELYTRA);
	static final Predicate<ItemStack> ROCKET = s -> s.is(Items.FIREWORK_ROCKET);
	static final Predicate<ItemStack> LOG = s -> s.is(ItemTags.LOGS);
	static final Predicate<ItemStack> PLANKS = s -> s.is(ItemTags.PLANKS);
	static final Predicate<ItemStack> STICK = s -> s.is(Items.STICK);
	static final Predicate<ItemStack> SHELL = s -> s.is(Items.SHULKER_SHELL);
	static final Predicate<ItemStack> CHEST = s -> s.is(Items.CHEST);
	static final Predicate<ItemStack> TABLE = s -> s.is(Items.CRAFTING_TABLE);
	static final Predicate<ItemStack> ENDER_CHEST = s -> s.is(Items.ENDER_CHEST);
	static final Predicate<ItemStack> DRAGON_HEAD = s -> s.is(Items.DRAGON_HEAD);
	static final Predicate<ItemStack> PICKAXE = s -> s.is(ItemTags.PICKAXES);
	static final Predicate<ItemStack> SWORD = s -> s.is(ItemTags.SWORDS);
	static final Predicate<ItemStack> BOX = Inv::isBox;
	static final Predicate<ItemStack> FOOD = s -> s.has(DataComponents.FOOD)
			&& !s.is(Items.CHORUS_FRUIT) && !s.is(Items.ROTTEN_FLESH) && !s.is(Items.SPIDER_EYE)
			&& !s.is(Items.POISONOUS_POTATO) && !s.is(Items.PUFFERFISH) && !s.is(Items.SUSPICIOUS_STEW);

	static boolean isBox(ItemStack s) {
		return s.getItem() instanceof BlockItem b && b.getBlock() instanceof ShulkerBoxBlock;
	}

	/** How many slots of a shulker box item are taken. */
	static int boxUsed(ItemStack s) {
		ItemContainerContents c = s.get(DataComponents.CONTAINER);
		if (c == null) return 0;
		return (int) Compat.contents(c).count();
	}

	static boolean boxHasElytra(ItemStack s) {
		ItemContainerContents c = s.get(DataComponents.CONTAINER);
		if (c == null) return false;
		return Compat.contents(c).anyMatch(in -> in.is(Items.ELYTRA));
	}

	/** Uses an elytra has left before it stops working. */
	static int uses(ItemStack s) {
		return s.isEmpty() ? 0 : s.getMaxDamage() - s.getDamageValue() - 1;
	}

	static int count(LocalPlayer p, Predicate<ItemStack> what) {
		int n = 0;
		Inventory inv = p.getInventory();
		for (int i = 0; i < 36; i++) {
			ItemStack s = inv.getItem(i);
			if (!s.isEmpty() && what.test(s)) n += s.getCount();
		}
		return n;
	}

	static int find(LocalPlayer p, Predicate<ItemStack> what) {
		Inventory inv = p.getInventory();
		for (int i = 0; i < 36; i++) {
			ItemStack s = inv.getItem(i);
			if (!s.isEmpty() && what.test(s)) return i;
		}
		return -1;
	}

	static int freeSlots(LocalPlayer p) {
		int n = 0;
		for (int i = 0; i < 36; i++) if (p.getInventory().getItem(i).isEmpty()) n++;
		return n;
	}

	/** The slot of {@code menu} that shows inventory index {@code inv}, or -1. */
	static int menuSlot(LocalPlayer p, AbstractContainerMenu menu, int inv) {
		for (Slot s : menu.slots) {
			if (s.container == p.getInventory() && s.getContainerSlot() == inv) return s.index;
		}
		return -1;
	}

	/** The inventory clicks the bot uses. */
	enum Act { PICKUP, QUICK_MOVE, SWAP, THROW }

	static void click(Minecraft mc, int slot, int button, Act type) {
		Compat.click(mc, slot, button, type);
	}

	/**
	 * Puts something matching {@code what} in the hand. Prefers the hotbar; otherwise swaps it
	 * into hotbar slot {@code spare}. False if there is none.
	 */
	static boolean hold(Minecraft mc, Predicate<ItemStack> what, int spare) {
		LocalPlayer p = mc.player;
		Inventory inv = p.getInventory();
		if (what.test(inv.getItem(Compat.selected(p)))) return true;
		for (int i = 0; i < 9; i++) {
			if (!inv.getItem(i).isEmpty() && what.test(inv.getItem(i))) {
				Compat.select(p, i);
				return true;
			}
		}
		int from = find(p, what);
		if (from < 0) return false;
		int slot = menuSlot(p, p.containerMenu, from);
		if (slot < 0) return false;
		click(mc, slot, spare, Act.SWAP);
		Compat.select(p, spare);
		return true;
	}

	/** Holds something that is not a tool, so breaking a block by hand wears nothing out. */
	static void holdHarmless(Minecraft mc) {
		hold(mc, s -> s.isEmpty() || !s.isDamageableItem(), 6);
		LocalPlayer p = mc.player;
		if (p.getInventory().getItem(Compat.selected(p)).isDamageableItem()) {
			for (int i = 0; i < 9; i++) {
				if (!p.getInventory().getItem(i).isDamageableItem()) {
					Compat.select(p, i);
					return;
				}
			}
		}
	}

	/**
	 * Fills crafting grid slots of the open menu with {@code each} items matching {@code what}
	 * per slot, one source stack per slot so different wood types never swap places. False if
	 * there isn't enough.
	 */
	static boolean fill(Minecraft mc, Predicate<ItemStack> what, int[] cells, int each) {
		LocalPlayer p = mc.player;
		AbstractContainerMenu m = p.containerMenu;
		for (int cell : cells) {
			int guard = 0;
			while (m.getSlot(cell).getItem().getCount() < each) {
				if (guard++ > 8) return false;
				ItemStack in = m.getSlot(cell).getItem();
				int src = -1;
				for (Slot s : m.slots) {
					if (s.container != p.getInventory()) continue;
					ItemStack st = s.getItem();
					if (st.isEmpty() || !what.test(st)) continue;
					if (!in.isEmpty() && !ItemStack.isSameItemSameComponents(st, in)) continue;
					src = s.index;
					if (st.getCount() >= each) break;
				}
				if (src < 0) return false;
				click(mc, src, 0, Act.PICKUP);
				int need = each - m.getSlot(cell).getItem().getCount();
				for (int i = 0; i < need && !m.getCarried().isEmpty(); i++) click(mc, cell, 1, Act.PICKUP);
				if (!m.getCarried().isEmpty()) click(mc, src, 0, Act.PICKUP);
			}
		}
		return true;
	}

	/** Puts anything left in the open menu's crafting grid back into the inventory. */
	static void clearGrid(Minecraft mc, int first, int last) {
		AbstractContainerMenu m = mc.player.containerMenu;
		for (int i = first; i <= last; i++) {
			if (!m.getSlot(i).getItem().isEmpty()) click(mc, i, 0, Act.QUICK_MOVE);
		}
	}
}
