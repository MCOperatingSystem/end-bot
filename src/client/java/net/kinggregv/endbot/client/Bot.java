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

import net.kinggregv.endbot.client.Inv.Act;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Shulker;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.inventory.ShulkerBoxMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * The bot. Flies square lanes around the End's center, further out each round, with an
 * elytra and rockets. When an item frame holding an elytra comes into view (End ships) it
 * glides down onto the deck right above it, digs down into the room, punches the elytra out of
 * the frame and picks it up, kills shulkers it can reach for their shells, crafts shulker boxes
 * (logs make the chests and the crafting table; the player brings the sword and pickaxe), packs
 * the elytras in, puts full boxes in an ender chest if it has one, eats when hungry, swaps to a fresh
 * elytra when the worn one wears out, then flies back to where it left its lane.
 *
 * <p>Everything in the air happens every tick in {@link #plan()}; everything on the ground is a
 * queue of small steps ({@link #script}).
 */
final class Bot {
	static final int RING_HOTBAR = 8; // rockets go here
	/** Elytra uses (seconds of flight) kept back for finding land and sinking down onto it. */
	static final int LAND_RESERVE = 100;
	static final int TOOL_HOTBAR = 7; // tools and food go here

	private final Minecraft mc;
	Progress prog;
	boolean running;
	String status = "";

	// flying
	private int rocketCd;
	private boolean climbing;
	private int airTicks;
	private int groundTicks;
	private int verticalHold;
	private int exitTries; // walk-outs to open sky since the last flight
	private boolean boostAfterTakeoff;

	// ground steps
	private final Deque<Step> script = new ArrayDeque<>();
	private Target target;
	private final Map<Long, Target> seen = new HashMap<>();
	private String stopWhenLanded;
	private Landing safeLanding;
	private int tick;
	private boolean recovering;
	private Vec3 recoverAt;
	private int fleeTicks;

	Bot(Minecraft mc) {
		this.mc = mc;
	}

	// ---------------------------------------------------------------- start / stop

	void start() {
		LocalPlayer p = mc.player;
		if (p == null || mc.level == null) return;
		if (!mc.level.dimension().equals(Level.END)) {
			Compat.chat(p, "Go to the End first, then start me again.");
			return;
		}
		if (!p.getItemBySlot(EquipmentSlot.CHEST).is(net.minecraft.world.item.Items.ELYTRA) && Inv.find(p, Inv.ELYTRA) < 0) {
			Compat.chat(p, "I need an elytra (worn or in your inventory).");
			return;
		}
		if (Inv.count(p, Inv.ROCKET) < 16) {
			Compat.chat(p, "I need firework rockets, at least 16 (more is better: a stack lasts a few thousand blocks).");
			return;
		}
		prog = Progress.load(mc);
		if (prog.spacing == 0) {
			// item frames show up within 160 blocks (less if the server's view distance is lower)
			int view = Math.min(10, mc.options.getEffectiveRenderDistance() - 1) * 16;
			prog.spacing = Math.max(64, 2 * view - 32);
			prog.save();
		}
		if (prog.finished) {
			Compat.chat(p, "This world's End is already done out to the world border. /endbot reset starts over.");
			return;
		}
		script.clear();
		seen.clear();
		target = null;
		stopWhenLanded = null;
		safeLanding = null;
		climbing = false;
		recovering = false;
		running = true;
		if (Inv.freeSlots(p) < 3) {
			Compat.chat(p, "Tip: keep a few inventory slots empty for the elytras and shulker shells I find. I'll stop when there's no room left.");
		}
		if (p.onGround()) {
			// shulker boxes from shells it already has, full boxes into the ender chest
			script.add(say("getting ready"));
			script.add(later(this::workshop));
		}
		Compat.chat(p, "Started. " + prog.shipsLooted + " elytra frames looted so far in this world. Press the End Bot key or /endbot stop to stop.");
	}

	void stop(String why) {
		if (!running) return;
		running = false;
		releaseKeys();
		script.clear();
		LocalPlayer p = mc.player;
		if (p != null) {
			if (p.containerMenu != p.inventoryMenu) p.closeContainer();
			if (mc.gameMode != null) mc.gameMode.stopDestroyBlock();
			Compat.chat(p, "Stopped: " + why);
		}
		if (prog != null) prog.save();
	}

	// ---------------------------------------------------------------- every tick

	void tick() {
		if (!running) return;
		LocalPlayer p = mc.player;
		ClientLevel level = mc.level;
		if (p == null || level == null) {
			running = false;
			if (prog != null) prog.save();
			return;
		}
		if (p.isDeadOrDying()) {
			stop("I died at " + p.blockPosition().toShortString() + ". Sorry!");
			return;
		}
		if (!level.dimension().equals(Level.END)) {
			stop("not in the End anymore.");
			return;
		}
		tick++;
		releaseKeys();
		if (rocketCd > 0) rocketCd--;
		if (tick % 10 == 0) scanFrames();
		if (tick % 20 == 0) Compat.overlay(p, "End Bot: " + status + "  |  elytras " + Inv.count(p, Inv.ELYTRA)
				+ " loose, " + prog.elytras + " total  |  rockets " + Inv.count(p, Inv.ROCKET));
		if (tick % 1200 == 0) prog.save();

		emergencyElytraSwap(p);
		if (!script.isEmpty() && !p.onGround() && !p.isFallFlying() && p.getDeltaMovement().y < -1.2) {
			failTarget("fell off");
		}

		hitBullets(p);
		if (tick % 5 == 0 && angryEnderman(p)) {
			if (fleeTicks <= 0) {
				recoverAt = p.position();
				if (!script.isEmpty() || p.containerMenu != p.inventoryMenu) {
					releaseKeys();
					script.clear();
					if (p.containerMenu != p.inventoryMenu) p.closeContainer();
					mc.gameMode.stopDestroyBlock();
				}
				if (target != null && target.landing != null) target.landing.phase = Phase.FLY;
			}
			fleeTicks = 400;
		}
		if (fleeTicks > 0) fleeTicks--;

		if (!script.isEmpty()) {
			Step step = script.peekFirst();
			try {
				if (step.tick()) script.remove(step);
			} catch (Fail f) {
				failTarget(f.getMessage());
			}
			return;
		}
		plan();
	}

	private void plan() {
		LocalPlayer p = mc.player;
		if (!p.isFallFlying() && !p.getItemBySlot(EquipmentSlot.CHEST).is(net.minecraft.world.item.Items.ELYTRA)) {
			if (!equipBestElytra()) {
				stop("no elytra left to wear.");
				return;
			}
		}

		boolean grounded = p.onGround() && !p.isFallFlying();
		groundTicks = grounded ? groundTicks + 1 : 0;

		if (fleeTicks > 0) {
			status = "an enderman is angry at me, waiting it out in the air";
			double a = tick / 160.0;
			Vec3 aim = recoverAt.add(Math.cos(a) * 50, 0, Math.sin(a) * 50);
			fly(new Vec3(aim.x, Math.max(recoverAt.y + 45, Config.get().cruiseLow), aim.z), Mode.GOTO);
			return;
		}
		if (p.getHealth() < 9 && !recovering) {
			recovering = true;
			recoverAt = p.position();
		}
		if (recovering) {
			if (p.getHealth() >= 18 || (Inv.find(p, Inv.FOOD) < 0 && p.getFoodData().getFoodLevel() < 18)) {
				recovering = false;
			} else {
				recover(p, grounded);
				return;
			}
		}

		if (stopWhenLanded == null) {
			int rockets = Inv.count(p, Inv.ROCKET);
			if (rockets < 12) stopWhenLanded = "out of rockets. Give me more and start me again, I'll carry on where I stopped.";
			// an elytra loses 1 durability per second of flight; sinking down from cruise height alone takes
			// about 30 seconds and finding land between the outer islands can take a minute or more
			else if (flightLeft(p) < LAND_RESERVE) stopWhenLanded = "my elytra is almost broken and I have no other one. Give me another (or mend it) and start me again.";
		}
		boolean critical = flightLeft(p) < LAND_RESERVE / 2;
		if (stopWhenLanded != null && target != null && critical
				&& horizontal(p.position(), Vec3.atCenterOf(target.frame)) > 200) {
			target = null; // too far to reach on what's left of the elytra: land first
		}
		if (stopWhenLanded != null && target == null) {
			landSafely();
			return;
		}

		if (target == null) target = pickTarget();
		if (target != null) {
			visit(target, grounded);
			return;
		}
		route();
	}

	// ---------------------------------------------------------------- the lanes

	/** Corner {@code k} of the route: squares around the center, one lane apart, each with 5 corners (back to the start). */
	private Vec3 waypoint(int k) {
		int s = prog.spacing;
		int first = Math.max(1, (int) Math.ceil(prog.innerRadius / (double) s));
		int ring = first + k / 5;
		int r = ring * s;
		int[][] corners = {{r, -r}, {r, r}, {-r, r}, {-r, -r}, {r, -r}};
		int[] c = corners[k % 5];
		var border = mc.level.getWorldBorder();
		double x = clamp(prog.centerX + c[0], border.getMinX() + 48, border.getMaxX() - 48);
		double z = clamp(prog.centerZ + c[1], border.getMinZ() + 48, border.getMaxZ() - 48);
		return new Vec3(x, Config.get().cruiseLow + 20, z);
	}

	private boolean ringOutsideBorder(int k) {
		int first = Math.max(1, (int) Math.ceil(prog.innerRadius / (double) prog.spacing));
		long r = (long) (first + k / 5) * prog.spacing;
		var border = mc.level.getWorldBorder();
		return prog.centerX - r < border.getMinX() && prog.centerX + r > border.getMaxX()
				&& prog.centerZ - r < border.getMinZ() && prog.centerZ + r > border.getMaxZ();
	}

	private void route() {
		LocalPlayer p = mc.player;
		if (ringOutsideBorder(prog.waypoint)) {
			prog.finished = true;
			prog.save();
			stopWhenLanded = "the whole End is done, out to the world border!";
			return;
		}
		Vec3 goal;
		if (prog.resume != null) {
			goal = new Vec3(prog.resume[0], Config.get().cruiseLow + 20, prog.resume[2]);
			status = "back to my lane";
			if (horizontal(p.position(), goal) < 24) {
				prog.resume = null;
				prog.save();
			}
		} else {
			goal = waypoint(prog.waypoint);
			status = "flying lane " + (prog.waypoint / 5 + 1) + ", corner " + (prog.waypoint % 5 + 1) + " (" + (int) goal.x + ", " + (int) goal.z + ")";
			if (horizontal(p.position(), goal) < 24) {
				prog.waypoint++;
				prog.save();
			}
		}
		fly(goal, Mode.CRUISE);
	}

	// ---------------------------------------------------------------- finding elytra frames

	private static final class Target {
		final BlockPos frame;
		int entityId;
		Landing landing;
		BlockPos feet; // where to stand in the room under the frame
		int missing;
		boolean taken; // the bot has its elytra

		Target(BlockPos frame, int entityId) {
			this.frame = frame;
			this.entityId = entityId;
		}
	}

	private void scanFrames() {
		for (Entity e : mc.level.entitiesForRendering()) {
			if (e instanceof ItemFrame f && f.getItem().is(net.minecraft.world.item.Items.ELYTRA)) {
				long key = f.blockPosition().asLong();
				if (prog.done.contains(key) || prog.failed.getOrDefault(key, 0) >= 3) continue;
				Target t = seen.computeIfAbsent(key, k -> new Target(f.blockPosition(), f.getId()));
				t.entityId = f.getId();
			}
		}
	}

	private Target pickTarget() {
		LocalPlayer p = mc.player;
		Target best = seen.values().stream()
				.filter(t -> !prog.done.contains(t.frame.asLong()) && prog.failed.getOrDefault(t.frame.asLong(), 0) < 3)
				.min(Comparator.comparingDouble(t -> t.frame.distToCenterSqr(p.position())))
				.orElse(null);
		if (best != null && prog.resume == null && target == null) {
			prog.resume = new double[] {p.getX(), p.getY(), p.getZ()};
			prog.save();
		}
		return best;
	}

	private ItemFrame frameAt(BlockPos pos) {
		for (ItemFrame f : mc.level.getEntitiesOfClass(ItemFrame.class, new AABB(pos).inflate(0.5))) {
			if (f.blockPosition().equals(pos)) return f;
		}
		return null;
	}

	private void markDone(Target t, boolean looted) {
		long key = t.frame.asLong();
		prog.done.add(key);
		prog.failed.remove(key);
		if (looted) prog.shipsLooted++;
		prog.save();
		seen.remove(key);
		if (target == t) target = null;
	}

	private void failTarget(String why) {
		LocalPlayer p = mc.player;
		releaseKeys();
		script.clear();
		if (p.containerMenu != p.inventoryMenu) p.closeContainer();
		mc.gameMode.stopDestroyBlock();
		EndBotClient.LOG.info("End Bot: {}", why);
		if (target != null) {
			long key = target.frame.asLong();
			int n = prog.failed.merge(key, 1, Integer::sum);
			status = why + (n >= 3 ? ", skipping this one" : ", trying again");
			target.landing = null;
			if (n >= 3) {
				seen.remove(key);
				target = null;
			}
			prog.save();
		} else {
			status = why;
		}
	}

	// ---------------------------------------------------------------- visiting a frame

	private void visit(Target t, boolean grounded) {
		LocalPlayer p = mc.player;
		ItemFrame f = frameAt(t.frame);
		double dist = horizontal(p.position(), Vec3.atCenterOf(t.frame));
		if (f != null && !f.getItem().is(net.minecraft.world.item.Items.ELYTRA) && dist < 64 && script.isEmpty()) {
			markDone(t, t.taken); // taken (by us, before something interrupted, or by someone else)
			status = t.taken ? "got that one" : "that elytra is already gone";
			return;
		}
		if (f == null && dist < 48) {
			if (++t.missing > 100) {
				markDone(t, false);
				return;
			}
		} else {
			t.missing = 0;
		}

		if (t.landing == null) {
			if (f != null && dist < 96) {
				if (!planLanding(t)) {
					prog.failed.put(t.frame.asLong(), 3);
					seen.remove(t.frame.asLong());
					target = null;
					status = "can't find a way in to that elytra, skipping it";
					prog.save();
					return;
				}
			} else {
				status = "flying to an elytra at " + t.frame.toShortString();
				fly(Vec3.atCenterOf(t.frame).add(0, 24, 0), dist > 300 ? Mode.CRUISE : Mode.GOTO);
				return;
			}
		}

		Landing l = t.landing;
		if (grounded && groundTicks > 4) {
			BlockPos feet = p.blockPosition();
			if (feet.getY() <= t.feet.getY() && horizontal(p.position(), Vec3.atBottomCenterOf(t.feet)) < 1.5) {
				// standing in the room under the frame already (started here or came back)
				queueLoot(t);
				return;
			}
			if (Math.abs(p.getY() - l.point.y) < 1.3 && horizontal(p.position(), l.point) < 12) {
				queueShip(t);
				return;
			}
			if (groundTicks == 5 && l.wasFlying && l.attempts < 6) {
				l.attempts++;
				l.wasFlying = false;
				if (l.attempts > 4) {
					failTarget("couldn't land on that ship");
					return;
				}
			}
		}
		status = "landing on the ship (" + l.phase.name().toLowerCase() + ", try " + (l.attempts + 1) + ")";
		approach(l);
	}

	// ---------------------------------------------------------------- landing

	/**
	 * Landing on a block: fly to a point above it, brake by pointing the nose up, then sink
	 * slowly onto it with the nose 30-45 degrees up (the elytra then falls about 0.1-0.2
	 * blocks a tick at a third of a block a tick forward: no fall or crash damage).
	 */
	private static final class Landing {
		final Vec3 point;
		Phase phase = Phase.FLY;
		boolean spinning;
		boolean wasFlying;
		int attempts;

		Landing(Vec3 point) {
			this.point = point;
		}
	}

	enum Phase { FLY, BRAKE, SINK }

	private boolean passable(BlockPos pos) {
		BlockState s = mc.level.getBlockState(pos);
		return s.getCollisionShape(mc.level, pos).isEmpty() && s.getFluidState().isEmpty();
	}

	private boolean solidTop(BlockPos pos) {
		return mc.level.getBlockState(pos).isFaceSturdy(mc.level, pos, Direction.UP);
	}

	/** Finds where to stand under the frame and a deck spot above it to land on and dig down from. */
	private boolean planLanding(Target t) {
		BlockPos f = t.frame;
		int y = f.getY();
		while (y > f.getY() - 8 && passable(new BlockPos(f.getX(), y - 1, f.getZ()))) y--;
		BlockPos under = new BlockPos(f.getX(), y, f.getZ());
		if (!solidTop(under.below())) return false;
		List<BlockPos> rooms = new ArrayList<>();
		rooms.add(under);
		for (Direction d : Direction.Plane.HORIZONTAL) rooms.add(under.relative(d));
		for (BlockPos room : rooms) {
			if (!passable(room) || !passable(room.above()) || !solidTop(room.below())) continue;
			BlockPos top = null;
			for (int dy = 2; dy < 14; dy++) {
				BlockPos b = room.above(dy);
				if (!passable(b) && passable(b.above()) && passable(b.above(2)) && openAbove(b.above(), 10)) {
					top = b;
					break;
				}
			}
			if (top == null) continue;
			if (mc.level.getBlockState(top).getDestroySpeed(mc.level, top) < 0) continue; // unbreakable
			Landing l = pathOnto(top.above());
			if (l == null) continue;
			t.feet = room;
			t.landing = l;
			EndBotClient.LOG.info("End Bot: elytra frame at {}: landing on {}, digging down to {}", f.toShortString(), top.above().toShortString(), room.toShortString());
			return true;
		}
		return false;
	}

	private boolean openAbove(BlockPos from, int height) {
		for (int i = 0; i < height; i++) if (!passable(from.above(i))) return false;
		return true;
	}

	/** A landing onto the top of the block below {@code feet} if there's room above it to sink down, or null. */
	private Landing pathOnto(BlockPos feet) {
		for (int dx = -1; dx <= 1; dx++) {
			for (int dz = -1; dz <= 1; dz++) {
				int from = dx == 0 && dz == 0 ? 0 : 1;
				for (int dy = from; dy < 18; dy++) {
					if (!passable(feet.offset(dx, dy, dz))) return null;
				}
			}
		}
		return new Landing(Vec3.atBottomCenterOf(feet));
	}

	private void approach(Landing l) {
		LocalPlayer p = mc.player;
		Vec3 pos = p.position();
		if (p.isFallFlying()) l.wasFlying = true;
		double dist = horizontal(pos, l.point);
		double speed = p.getDeltaMovement().horizontalDistance();
		if (!p.isFallFlying()) l.phase = Phase.FLY;
		switch (l.phase) {
			case FLY -> {
				Vec3 above = l.point.add(0, 8, 0);
				if (p.isFallFlying() && dist < 30 && pos.y > l.point.y + 3) {
					l.phase = Phase.BRAKE;
				} else {
					fly(above, horizontal(pos, above) > 300 ? Mode.CRUISE : Mode.GOTO);
					return;
				}
			}
			case BRAKE, SINK -> {
			}
		}
		if (pos.y < l.point.y - 1.5) {
			// sank past it: climb and try again
			l.phase = Phase.FLY;
			l.attempts++;
			if (l.attempts > 5) failTarget("couldn't land there");
			return;
		}
		float yaw = yawTo(pos, l.point);
		if (l.phase == Phase.BRAKE) {
			look(p, yaw, -30);
			if (speed < 0.5) l.phase = Phase.SINK;
			return;
		}
		// sink: glide to right above the spot at a third of a block a tick, then turn the nose
		// 90 degrees off the way the elytra is going, over and over: it then turns on the spot
		// and falls straight down at 0.3 blocks a tick (fall damage only starts at 0.5)
		if (dist > 24 && speed < 0.45) {
			l.phase = Phase.FLY; // blown off: fly back
			return;
		}
		if (l.spinning) {
			if (dist > 1.0) l.spinning = false;
		} else if (dist < 0.5) {
			l.spinning = true;
		}
		Vec3 v = p.getDeltaMovement();
		float heading = v.horizontalDistance() > 0.02 ? yawTo(Vec3.ZERO, v) : p.getYRot();
		look(p, l.spinning ? heading + 90 : yaw, -30, 100);
	}

	// ---------------------------------------------------------------- flying

	enum Mode { CRUISE, GOTO }

	private void fly(Vec3 goal, Mode mode) {
		LocalPlayer p = mc.player;
		if (!p.isFallFlying()) {
			takeOff(goal);
			return;
		}
		airTicks = 0;
		exitTries = 0;
		Vec3 pos = p.position();
		float yaw = yawTo(pos, goal);
		double speed = p.getDeltaMovement().length();
		if (verticalHold > 0) {
			verticalHold--;
			look(p, yaw, -90);
			if (boostAfterTakeoff) {
				boostAfterTakeoff = false;
				rocket(true);
			}
			return;
		}
		if (boostAfterTakeoff) {
			boostAfterTakeoff = false;
			look(p, yaw, -35);
			rocket(true);
			return;
		}
		float pitch;
		Config c = Config.get();
		if (mode == Mode.CRUISE) {
			if (pos.y < c.cruiseLow) climbing = true;
			else if (pos.y > c.cruiseHigh) climbing = false;
			if (climbing) {
				pitch = -35;
				if (speed < 2.0) rocket();
			} else {
				double h = p.getDeltaMovement().horizontalDistance();
				pitch = h < 0.6 ? 20 : h > 1.4 ? 0 : 6;
			}
		} else {
			double dy = goal.y - pos.y;
			double dh = horizontal(pos, goal);
			pitch = (float) clamp(-Math.toDegrees(Math.atan2(dy, dh)), -40, 35);
			if (dy > -dh * 0.15 && speed < 1.1) rocket();
			else if (speed < 0.45 && pitch < 15) pitch = 15;
		}
		float[] away = avoid(p, yaw, pos.distanceTo(goal) + 6);
		if (away != null) {
			yaw = away[0];
			pitch = away[1];
			rocket();
			look(p, yaw, pitch, 45);
			return;
		}
		look(p, yaw, pitch);
	}

	/**
	 * Looks ahead along the way the elytra is going (2 seconds, at least 12 blocks), with lines from the
	 * feet, the head and both sides. When something is in the way, returns the nearest clear way out
	 * (yaw, pitch): climbing first, then turning further and further away; straight up if nothing is clear.
	 * Null when the way ahead is clear.
	 */
	private float[] avoid(LocalPlayer p, float wantedYaw, double goalDistance) {
		Vec3 v = p.getDeltaMovement();
		// only up to just past where it's going: what's behind the goal doesn't matter
		double range = Math.min(clamp(v.length() * 40, 12, 64), Math.max(6, goalDistance));
		Vec3 dir = v.lengthSqr() > 0.01 ? v.normalize() : p.getViewVector(1f);
		if (clearLine(p, dir, range)) return null;
		float heading = v.horizontalDistance() > 0.05 ? yawTo(Vec3.ZERO, v) : wantedYaw;
		for (float turn : new float[] {0, 25, -25, 50, -50, 80, -80, 120, -120, 180}) {
			for (float pitch : new float[] {-30, -55}) {
				Vec3 d = Vec3.directionFromRotation(pitch, heading + turn);
				if (clearLine(p, d, range)) return new float[] {heading + turn, pitch};
			}
		}
		return new float[] {heading, -90};
	}

	private boolean clearLine(LocalPlayer p, Vec3 dir, double range) {
		Vec3 side = new Vec3(-dir.z, 0, dir.x);
		if (side.lengthSqr() < 1e-4) side = new Vec3(1, 0, 0);
		side = side.normalize().scale(0.5);
		Vec3 base = p.position();
		for (Vec3 from : new Vec3[] {base.add(0, 0.3, 0), base.add(0, 1.5, 0), base.add(side).add(0, 0.6, 0), base.subtract(side).add(0, 0.6, 0)}) {
			Vec3 to = from.add(dir.scale(range));
			if (mc.level.clip(new ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, p)).getType() != HitResult.Type.MISS) return false;
		}
		return true;
	}

	private void takeOff(Vec3 goal) {
		LocalPlayer p = mc.player;
		if (p.onGround() && groundTicks > 4 && !skyOver(p)) {
			// under a roof (inside a ship): walk out to open sky first, dig a way up if there's no way out
			if (++exitTries > 4) {
				stop("I'm stuck under a roof and can't get out to open sky. Move me outside and start me again.");
				return;
			}
			script.add(say("walking out to open sky"));
			script.add(walkOut());
			return;
		}
		boolean inHole = roofed(p);
		float yaw = yawTo(p.position(), goal);
		if (p.onGround()) {
			airTicks = 0;
			look(p, yaw, inHole ? -90 : -30);
			if (groundTicks > 8) p.jumpFromGround();
			status = "taking off";
			return;
		}
		airTicks++;
		look(p, yaw, inHole ? -90 : -30);
		if (airTicks >= 2 && !p.isFallFlying() && p.tryToStartFallFlying()) {
			p.connection.send(new ServerboundPlayerCommandPacket(p, ServerboundPlayerCommandPacket.Action.START_FALL_FLYING));
			boostAfterTakeoff = true;
			verticalHold = 14; // straight up first: nothing to hit, whatever is around
		}
	}

	/** True if nothing is above any block the player stands in, all the way up. */
	private boolean skyOver(LocalPlayer p) {
		AABB b = p.getBoundingBox();
		int y = Mth.floor(b.minY);
		for (int x = Mth.floor(b.minX); x <= Mth.floor(b.maxX - 1e-4); x++) {
			for (int z = Mth.floor(b.minZ); z <= Mth.floor(b.maxZ - 1e-4); z++) {
				if (!sky(new BlockPos(x, y, z))) return false;
			}
		}
		return true;
	}

	private boolean sky(BlockPos feet) {
		return mc.level.getHeight(Heightmap.Types.MOTION_BLOCKING, feet.getX(), feet.getZ()) <= feet.getY();
	}

	private boolean standable(BlockPos feet) {
		BlockPos below = feet.below();
		return passable(feet) && passable(feet.above())
				&& !mc.level.getBlockState(below).getCollisionShape(mc.level, below).isEmpty();
	}

	/** Shortest walk (steps up 1, drops up to 3) to a spot with open sky, or null if there's none nearby. */
	private List<BlockPos> pathToSky(BlockPos start) {
		return pathTo(start, c -> c != start && sky(c));
	}

	/** Shortest walk (steps up 1, drops up to 3) from start to a cell that passes {@code goal}, or null. */
	private List<BlockPos> pathTo(BlockPos start, Predicate<BlockPos> goal) {
		Map<BlockPos, BlockPos> from = new HashMap<>();
		Deque<BlockPos> open = new ArrayDeque<>();
		from.put(start, start);
		open.add(start);
		while (!open.isEmpty() && from.size() < 30000) {
			BlockPos c = open.poll();
			if (goal.test(c)) {
				List<BlockPos> path = new ArrayList<>();
				for (BlockPos at = c; at != start; at = from.get(at)) path.add(0, at);
				return path;
			}
			for (Direction d : Direction.Plane.HORIZONTAL) {
				for (int dy : new int[] {0, 1, -1, -2, -3}) {
					BlockPos n = c.relative(d).above(dy);
					if (from.containsKey(n)) continue;
					if (Math.abs(n.getX() - start.getX()) > 48 || Math.abs(n.getZ() - start.getZ()) > 48 || Math.abs(n.getY() - start.getY()) > 24) continue;
					if (!standable(n)) continue;
					if (dy == 1 && !passable(c.above(2))) continue; // room to jump
					boolean clear = true;
					for (int k = 0; k > dy && clear; k--) clear = passable(c.relative(d).above(k + 1)) && passable(c.relative(d).above(k)); // room to drop
					if (!clear) continue;
					from.put(n, c);
					open.add(n);
					if (dy == 0 || dy == 1) break; // don't also drop from a spot we can walk onto
				}
			}
		}
		return null;
	}

	/** Walks out of a ship (or any roofed place) to open sky, digging a staircase up if there's no way out. */
	private Step walkOut() {
		List<BlockPos>[] path = new List[1];
		int[] i = {0}, stuck = {0}, replans = {0};
		Direction[] dig = {null};
		return new Timed("walking out", 2400) {
			@Override
			boolean run() {
				LocalPlayer p = mc.player;
				if (path[0] == null && dig[0] == null) {
					path[0] = pathToSky(p.blockPosition());
					i[0] = 0;
					if (path[0] == null) {
						dig[0] = digDirection(p.blockPosition());
						status = "no way out, digging up to open sky";
					}
				}
				if (dig[0] != null) return digUp(p, dig);
				if (i[0] >= path[0].size()) {
					releaseKeys();
					return true;
				}
				BlockPos cell = path[0].get(i[0]);
				Vec3 c = Vec3.atBottomCenterOf(cell);
				boolean last = i[0] == path[0].size() - 1;
				double dh = horizontal(p.position(), c);
				if (dh < (last ? 0.15 : 0.35) && Math.abs(p.getY() - cell.getY()) < 0.6 && p.onGround()) {
					i[0]++;
					stuck[0] = 0;
					return false;
				}
				if (++stuck[0] > 80) {
					// knocked off the path: plan again from here
					stuck[0] = 0;
					path[0] = null;
					if (++replans[0] > 4) {
						releaseKeys();
						return true;
					}
					return false;
				}
				if (last && dh < 0.6) {
					mc.options.keyUp.setDown(false);
					Vec3 v = p.getDeltaMovement();
					p.setDeltaMovement((c.x - p.getX()) * 0.35, v.y, (c.z - p.getZ()) * 0.35);
					return false;
				}
				look(p, yawTo(p.position(), c), 15);
				mc.options.keyUp.setDown(true);
				if (p.onGround() && (cell.getY() > p.getBlockY() || p.horizontalCollision)) p.jumpFromGround();
				return false;
			}
		};
	}

	/** The side where the roof ends soonest (a staircase that way reaches the sky first). */
	private Direction digDirection(BlockPos feet) {
		Direction best = Direction.NORTH;
		int bestK = Integer.MAX_VALUE;
		for (Direction d : Direction.Plane.HORIZONTAL) {
			for (int k = 1; k < 40 && k < bestK; k++) {
				BlockPos col = feet.relative(d, k).above(k);
				if (mc.level.getBlockState(col).getDestroySpeed(mc.level, col) < 0) break;
				if (sky(col)) {
					bestK = k;
					best = d;
					break;
				}
			}
		}
		return best;
	}

	/** One tick of digging a staircase up: clear head room and the next step, then climb onto it. */
	private boolean digUp(LocalPlayer p, Direction[] dir) {
		if (!p.onGround()) return false;
		BlockPos feet = p.blockPosition();
		if (sky(feet)) {
			// out: stand in the middle of this block so nothing overhead is in the way
			mc.gameMode.stopDestroyBlock();
			releaseKeys();
			Vec3 c = Vec3.atBottomCenterOf(feet);
			Vec3 v = p.getDeltaMovement();
			p.setDeltaMovement((c.x - p.getX()) * 0.35, v.y, (c.z - p.getZ()) * 0.35);
			return skyOver(p);
		}
		Direction d = dir[0];
		BlockPos ahead = feet.relative(d);
		BlockPos next;
		if (standable(ahead)) next = ahead;
		else if (!passable(ahead)) next = ahead.above(); // a step up onto the block ahead
		else {
			dir[0] = d.getClockWise(); // a hole ahead: don't fall in
			return false;
		}
		for (BlockPos b : new BlockPos[] {feet.above(2), next.above(), next}) {
			if (passable(b)) continue;
			if (mc.level.getBlockState(b).getDestroySpeed(mc.level, b) < 0) {
				dir[0] = d.getClockWise(); // bedrock or similar: turn
				return false;
			}
			mc.options.keyUp.setDown(false);
			if (!Inv.hold(mc, Inv.PICKAXE, TOOL_HOTBAR)) Inv.holdHarmless(mc);
			lookAt(p, Vec3.atCenterOf(b));
			mc.gameMode.continueDestroyBlock(b, d.getOpposite());
			Compat.swing(p);
			return false;
		}
		walkToward(p, Vec3.atBottomCenterOf(next));
		if (next.getY() > feet.getY()) p.jumpFromGround();
		return false;
	}

	/** True in a narrow hole (the shaft dug into a ship): blocks around the head on most sides. */
	private boolean roofed(LocalPlayer p) {
		BlockPos head = p.blockPosition().above(2);
		int n = 0;
		for (int dx = -1; dx <= 1; dx++) {
			for (int dz = -1; dz <= 1; dz++) {
				if ((dx != 0 || dz != 0) && !passable(head.offset(dx, 0, dz))) n++;
			}
		}
		return n >= 5;
	}

	private void rocket() {
		rocket(false);
	}

	private void rocket(boolean now) {
		if (rocketCd > 0 && !now) return;
		LocalPlayer p = mc.player;
		if (!p.isFallFlying()) return;
		if (p.isUsingItem()) return; // eating
		if (!Inv.hold(mc, Inv.ROCKET, RING_HOTBAR)) return;
		mc.gameMode.useItem(p, InteractionHand.MAIN_HAND);
		rocketCd = 28;
	}

	private void landSafely() {
		LocalPlayer p = mc.player;
		if (p.onGround() && !p.isFallFlying()) {
			stop(stopWhenLanded);
			return;
		}
		status = "looking for a place to land: " + stopWhenLanded;
		if (safeLanding == null || tick % 100 == 0) {
			Landing l = findSafeSpot();
			if (l != null) safeLanding = l;
		}
		if (safeLanding != null) approach(safeLanding);
		else route();
	}

	private Landing findSafeSpot() {
		LocalPlayer p = mc.player;
		BlockPos at = p.blockPosition();
		Landing best = null;
		double bestD = Double.MAX_VALUE;
		for (int dx = -192; dx <= 192; dx += 4) {
			for (int dz = -192; dz <= 192; dz += 4) {
				int x = at.getX() + dx, z = at.getZ() + dz;
				int y = mc.level.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z);
				if (y <= mc.level.getMinY() + 5 || y > p.getY()) continue;
				boolean flat = true;
				for (int ox = -1; ox <= 1 && flat; ox++) {
					for (int oz = -1; oz <= 1 && flat; oz++) {
						flat = mc.level.getHeight(Heightmap.Types.MOTION_BLOCKING, x + ox, z + oz) == y;
					}
				}
				if (!flat) continue;
				double d = dx * dx + dz * dz;
				if (d < bestD) {
					Landing l = pathOnto(new BlockPos(x, y, z));
					if (l != null) {
						best = l;
						bestD = d;
					}
				}
			}
		}
		return best;
	}

	/** Low on health: circle high up, away from shulkers, eating until healed. */
	private void recover(LocalPlayer p, boolean grounded) {
		status = "low on health, healing up";
		boolean hungry = p.getFoodData().getFoodLevel() < 20 && Inv.find(p, Inv.FOOD) >= 0;
		if (grounded) {
			if (hungry) script.add(eat());
			else script.add(waitTicks(40));
			return;
		}
		double a = tick / 160.0;
		Vec3 aim = recoverAt.add(Math.cos(a) * 60, 0, Math.sin(a) * 60);
		aim = new Vec3(aim.x, Math.max(recoverAt.y + 40, Config.get().cruiseLow), aim.z);
		fly(aim, Mode.GOTO);
		if (hungry && p.isFallFlying() && Inv.hold(mc, Inv.FOOD, TOOL_HOTBAR)) {
			mc.options.keyUse.setDown(true);
			if (!p.isUsingItem()) mc.gameMode.useItem(p, InteractionHand.MAIN_HAND);
		}
	}

	/** Shulker bullets within reach get punched out of the air. */
	private void hitBullets(LocalPlayer p) {
		if (tick % 4 != 0) return;
		for (net.minecraft.world.entity.projectile.ShulkerBullet b : mc.level.getEntitiesOfClass(net.minecraft.world.entity.projectile.ShulkerBullet.class, p.getBoundingBox().inflate(3))) {
			if (b.getBoundingBox().distanceToSqr(p.getEyePosition()) < 9) {
				mc.gameMode.attack(p, b);
				Compat.swing(p);
				return;
			}
		}
	}

	// ---------------------------------------------------------------- elytras worn

	/** Seconds of flight left on the worn elytra plus every usable loose one (they get swapped in as it wears out). */
	private int flightLeft(LocalPlayer p) {
		ItemStack worn = p.getItemBySlot(EquipmentSlot.CHEST);
		int n = worn.is(net.minecraft.world.item.Items.ELYTRA) ? Inv.uses(worn) : 0;
		for (int i = 0; i < 36; i++) {
			ItemStack s = p.getInventory().getItem(i);
			if (s.is(net.minecraft.world.item.Items.ELYTRA) && Inv.uses(s) > 10) n += Inv.uses(s) - 6;
		}
		return n;
	}

	private int spareElytra(LocalPlayer p) {
		int best = -1;
		for (int i = 0; i < 36; i++) {
			ItemStack s = p.getInventory().getItem(i);
			if (s.is(net.minecraft.world.item.Items.ELYTRA) && Inv.uses(s) > 10 && (best < 0 || Inv.uses(s) > Inv.uses(p.getInventory().getItem(best)))) best = i;
		}
		return best;
	}

	private boolean equipBestElytra() {
		LocalPlayer p = mc.player;
		int spare = spareElytra(p);
		if (spare < 0) return false;
		swapIntoChest(p, spare);
		return true;
	}

	/** Swaps inventory index {@code inv} with the chest armor slot, all in one tick so flight isn't interrupted. */
	private void swapIntoChest(LocalPlayer p, int inv) {
		if (p.containerMenu != p.inventoryMenu) p.closeContainer();
		int slot = Inv.menuSlot(p, p.inventoryMenu, inv);
		Inv.click(mc, slot, 0, Act.PICKUP);
		Inv.click(mc, 6, 0, Act.PICKUP);
		Inv.click(mc, slot, 0, Act.PICKUP);
	}

	private void emergencyElytraSwap(LocalPlayer p) {
		ItemStack worn = p.getItemBySlot(EquipmentSlot.CHEST);
		if (worn.is(net.minecraft.world.item.Items.ELYTRA) && Inv.uses(worn) < 6) {
			int spare = spareElytra(p);
			if (spare >= 0) swapIntoChest(p, spare);
		}
	}

	// ---------------------------------------------------------------- steps on the ground

	interface Step {
		/** True when finished; throws {@link Fail} to give up on the current elytra frame. */
		boolean tick();
	}

	static final class Fail extends RuntimeException {
		Fail(String why) {
			super(why, null, false, false);
		}
	}

	/** A step with a time limit. */
	private abstract static class Timed implements Step {
		private final int limit;
		private final String what;
		int t;

		Timed(String what, int limit) {
			this.what = what;
			this.limit = limit;
		}

		@Override
		public final boolean tick() {
			if (t++ > limit) throw new Fail(what + " took too long");
			return run();
		}

		abstract boolean run();
	}

	private Step once(Runnable r) {
		return () -> {
			r.run();
			return true;
		};
	}

	private Step later(java.util.function.Supplier<List<Step>> build) {
		return () -> {
			List<Step> steps = build.get();
			script.removeFirst();
			for (int i = steps.size() - 1; i >= 0; i--) script.addFirst(steps.get(i));
			return false; // already removed itself; the first new step runs next tick
		};
	}

	private Step say(String s) {
		return once(() -> status = s);
	}

	private Step waitTicks(int n) {
		int[] left = {n};
		return () -> --left[0] <= 0;
	}

	private void queueShip(Target t) {
		BlockPos deck = BlockPos.containing(t.landing.point);
		script.add(say("on the ship, fighting shulkers"));
		script.add(fightShulkers(400));
		script.add(collect(Inv.SHELL, 6));
		script.add(later(() -> dragonHead(t.frame, deck)));
		script.add(say("walking over the elytra"));
		script.add(walkTo(deck, 300));
		script.add(say("digging down to the elytra"));
		script.add(dig(t));
		queueLoot(t);
	}

	private void queueLoot(Target t) {
		// make room first: the dug blocks, then loose elytras into boxes, then full boxes away
		script.add(once(this::dropJunk));
		script.add(later(this::pack));
		script.add(later(this::deposit));
		script.add(once(() -> {
			if (Inv.freeSlots(mc.player) == 0) stop("my inventory is full. Empty it (or give me an ender chest) and start me again.");
		}));
		script.add(say("taking the elytra"));
		script.add(grabElytra(t));
		script.add(fightShulkers(300));
		script.add(collect(Inv.SHELL, 5));
		script.add(say("crafting and packing"));
		script.add(later(this::workshop));
		script.add(walkTo(t.feet, 200));
		script.add(once(() -> markDone(t, true)));
	}

	// ---------------------------------------------------------------- dragon head

	/**
	 * Takes the dragon head off the ship's bow. It hangs on the side of a block over the void, so a
	 * block goes under it first to catch the drop, the block it hangs on is broken to make a flat walk
	 * out to it, and the bot sneaks out (can't walk off the edge) to pick it up, then walks back to the deck.
	 */
	private List<Step> dragonHead(BlockPos near, BlockPos deck) {
		List<Step> s = new ArrayList<>();
		LocalPlayer p = mc.player;
		BlockPos head = null;
		for (BlockPos b : BlockPos.betweenClosed(near.offset(-24, -10, -24), near.offset(24, 10, 24))) {
			if (mc.level.getBlockState(b).is(net.minecraft.world.level.block.Blocks.DRAGON_WALL_HEAD)) {
				head = b.immutable();
				break;
			}
		}
		if (head == null) return s;
		Direction out = mc.level.getBlockState(head).getValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.HORIZONTAL_FACING);
		BlockPos support = head.relative(out.getOpposite());
		BlockPos stand = support.relative(out.getOpposite());
		BlockPos catcher = head.below();
		boolean ok = standable(stand) && passable(support.above()) && passable(head.above())
				&& !passable(support.below()) && mc.level.getBlockState(support).getDestroySpeed(mc.level, support) >= 0
				&& (!passable(catcher) || !passable(support.below()));
		List<BlockPos> path = ok ? digPathTo(p.blockPosition(), stand) : null;
		if (path == null) {
			EndBotClient.LOG.info("End Bot: no way to the dragon head at {}, leaving it", head.toShortString());
			return s;
		}
		BlockPos h = head;
		int before = Inv.count(p, Inv.DRAGON_HEAD);
		boolean[] abort = {false};
		s.add(say("getting the dragon head"));
		s.add(followPath(path, abort));
		// a 3x3 floor under the head: the drop pops out sideways and a single block often misses it
		Direction side = out.getClockWise();
		List<BlockPos> floor = new ArrayList<>();
		for (int f = -1; f <= 1; f++) {
			for (int w = -1; w <= 1; w++) floor.add(catcher.relative(out, f).relative(side, w));
		}
		floor.sort(Comparator.comparingInt(b -> b.distManhattan(catcher)));
		// planks rather than whole logs (a log makes 4): logs are what chests get made from
		s.add(guarded(abort, () -> {
			int junk = Inv.count(mc.player, PLACEABLE.and(Inv.LOG.or(Inv.PLANKS).negate()));
			List<Step> make = junk >= 8 || Inv.count(mc.player, Inv.LOG) == 0 ? List.of() : planks(8 - junk);
			script.removeFirst();
			for (int i = make.size() - 1; i >= 0; i--) script.addFirst(make.get(i));
			return false;
		}));
		s.add(guarded(abort, new Timed("putting blocks under the dragon head", 160) {
			@Override
			boolean run() {
				LocalPlayer p = mc.player;
				if (t % 4 != 1) return false;
				for (BlockPos b : floor) {
					if (!passable(b)) continue;
					for (Direction d : new Direction[] {Direction.DOWN, Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST}) {
						BlockPos against = b.relative(d);
						if (passable(against)) continue;
						if (!Inv.hold(mc, PLACEABLE.and(Inv.LOG.or(Inv.PLANKS).negate()), TOOL_HOTBAR) && !Inv.hold(mc, Inv.PLANKS, TOOL_HOTBAR)
								&& !Inv.hold(mc, PLACEABLE, TOOL_HOTBAR)) {
							if (passable(catcher)) abort[0] = true;
							return true;
						}
						Direction face = d.getOpposite();
						Vec3 hit = Vec3.atCenterOf(against).add(face.getStepX() * 0.5, face.getStepY() * 0.5, face.getStepZ() * 0.5);
						lookAt(p, hit);
						mc.gameMode.useItemOn(p, InteractionHand.MAIN_HAND, new BlockHitResult(hit, face, against, false));
						Compat.swing(p);
						return false;
					}
				}
				return floor.stream().noneMatch(Bot.this::passable) || t > 120 && !passable(catcher);
			}
		}));
		s.add(guarded(abort, mine(support)));
		s.add(guarded(abort, mine(h)));
		s.add(guarded(abort, sneakTo(h, Inv.DRAGON_HEAD, () -> Inv.count(mc.player, Inv.DRAGON_HEAD) > before)));
		s.add(guarded(abort, sneakTo(stand, null, () -> false)));
		s.add(once(() -> {
			releaseKeys();
			if (Inv.count(mc.player, Inv.DRAGON_HEAD) > before) status = "got the dragon head";
		}));
		s.add(soft(followPath(null, deck, new boolean[] {false})));
		return s;
	}

	/** Blocks to build with: junk blocks first (purpur, end stone), never containers or anything kept. */
	private final Predicate<ItemStack> PLACEABLE = st -> st.getItem() instanceof net.minecraft.world.item.BlockItem bi
			&& !(bi.getBlock() instanceof net.minecraft.world.level.block.EntityBlock) && !st.is(net.minecraft.world.item.Items.DRAGON_HEAD)
			&& !Inv.TABLE.test(st) && !Inv.BOX.test(st) && !Inv.CHEST.test(st) && !Inv.ENDER_CHEST.test(st)
			&& !bi.getBlock().defaultBlockState().getCollisionShape(net.minecraft.world.level.EmptyBlockGetter.INSTANCE, BlockPos.ZERO).isEmpty();

	/** A step whose failure only gets logged (the next steps cope from wherever the bot is). */
	private Step soft(Step step) {
		return () -> {
			try {
				return step.tick();
			} catch (Fail f) {
				EndBotClient.LOG.info("End Bot: {} at {}", f.getMessage(), mc.player.blockPosition().toShortString());
				releaseKeys();
				return true;
			}
		};
	}

	private Step guarded(boolean[] abort, Step step) {
		return () -> abort[0] || step.tick();
	}

	/** Breaks a block with the pickaxe (by hand if there's none). */
	private Step mine(BlockPos pos) {
		return new Timed("breaking a block", 300) {
			@Override
			boolean run() {
				LocalPlayer p = mc.player;
				if (passable(pos)) {
					mc.gameMode.stopDestroyBlock();
					return true;
				}
				if (!Inv.hold(mc, Inv.PICKAXE, TOOL_HOTBAR)) Inv.holdHarmless(mc);
				lookAt(p, Vec3.atCenterOf(pos));
				mc.gameMode.continueDestroyBlock(pos, Direction.UP);
				Compat.swing(p);
				return false;
			}
		};
	}

	/** Sneaks (so it can't step off an edge) to the middle of a cell; done there, or early when {@code done}. */
	private Step sneakTo(BlockPos cell, Predicate<ItemStack> chase, java.util.function.BooleanSupplier done) {
		Vec3 to = Vec3.atBottomCenterOf(cell);
		return new Timed("sneaking", 160) {
			@Override
			boolean run() {
				LocalPlayer p = mc.player;
				mc.options.keyShift.setDown(true);
				if (done.getAsBoolean()) {
					releaseKeys();
					return true;
				}
				Vec3 c = to;
				ItemEntity drop = chase == null ? null : nearestItem(chase, 4);
				if (drop != null) c = drop.position();
				double dh = horizontal(p.position(), c);
				if (dh < 0.5) {
					mc.options.keyUp.setDown(false);
					Vec3 v = p.getDeltaMovement();
					p.setDeltaMovement((c.x - p.getX()) * 0.3, v.y, (c.z - p.getZ()) * 0.3);
					if (dh < 0.15 && t > 40) {
						releaseKeys();
						return true;
					}
					return false;
				}
				look(p, yawTo(p.position(), c), 30);
				mc.options.keyUp.setDown(true);
				return false;
			}
		};
	}

	private Step followPath(List<BlockPos> path, boolean[] abort) {
		return followPath(path, null, abort);
	}

	/** Something in the way that can be mined out of a path: not bedrock-like, not a chest or other block entity. */
	private boolean diggable(BlockPos pos) {
		if (passable(pos)) return true;
		BlockState st = mc.level.getBlockState(pos);
		return st.getDestroySpeed(mc.level, pos) >= 0 && st.getDestroySpeed(mc.level, pos) < 20 && mc.level.getBlockEntity(pos) == null
				&& st.getFluidState().isEmpty();
	}

	private int digCost(BlockPos pos) {
		return passable(pos) ? 0 : 6;
	}

	/**
	 * Cheapest walk from start to goal where blocks in the way may be mined (end rods, a purpur block
	 * on a narrow deck): each block to mine costs as much as six steps. Steps up 1 or down 1.
	 */
	private List<BlockPos> digPathTo(BlockPos start, BlockPos goal) {
		Map<BlockPos, BlockPos> from = new HashMap<>();
		Map<BlockPos, Integer> cost = new HashMap<>();
		java.util.PriorityQueue<BlockPos> open = new java.util.PriorityQueue<>(Comparator.comparingInt(c -> cost.get(c) + c.distManhattan(goal)));
		cost.put(start, 0);
		open.add(start);
		while (!open.isEmpty() && cost.size() < 20000) {
			BlockPos c = open.poll();
			if (c.equals(goal)) {
				List<BlockPos> path = new ArrayList<>();
				for (BlockPos at = c; !at.equals(start); at = from.get(at)) path.add(0, at);
				return path;
			}
			for (Direction d : Direction.Plane.HORIZONTAL) {
				for (int dy = -1; dy <= 1; dy++) {
					BlockPos n = c.relative(d).above(dy);
					if (Math.abs(n.getX() - start.getX()) > 32 || Math.abs(n.getZ() - start.getZ()) > 32 || Math.abs(n.getY() - start.getY()) > 12) continue;
					BlockPos floor = n.below();
					if (mc.level.getBlockState(floor).getCollisionShape(mc.level, floor).isEmpty()) continue;
					if (!diggable(n) || !diggable(n.above())) continue;
					int step = 1 + digCost(n) + digCost(n.above());
					if (dy == 1) {
						if (!diggable(c.above(2))) continue;
						step += digCost(c.above(2));
					}
					if (dy == -1) {
						if (!diggable(n.above(2))) continue;
						step += digCost(n.above(2));
					}
					int nc = cost.get(c) + step;
					Integer old = cost.get(n);
					if (old != null && old <= nc) continue;
					cost.put(n, nc);
					from.put(n, c);
					open.add(n);
				}
			}
		}
		return null;
	}

	/** Walks a path from {@link #pathTo} (planned on the first tick toward {@code goal} if {@code path} is null). */
	private Step followPath(List<BlockPos> given, BlockPos goal, boolean[] abort) {
		List<BlockPos>[] path = new List[] {given};
		int[] i = {0}, stuck = {0};
		return new Timed("walking a path", 900) {
			@Override
			boolean run() {
				LocalPlayer p = mc.player;
				if (path[0] == null) {
					path[0] = digPathTo(p.blockPosition(), goal);
					if (path[0] == null) {
						// no walkable way: fall back to walking straight there
						path[0] = new ArrayList<>(List.of(goal));
					}
				}
				if (i[0] >= path[0].size()) {
					releaseKeys();
					return true;
				}
				BlockPos cell = path[0].get(i[0]);
				Vec3 c = Vec3.atBottomCenterOf(cell);
				boolean last = i[0] == path[0].size() - 1;
				double dh = horizontal(p.position(), c);
				if (dh < (last ? 0.15 : 0.35) && Math.abs(p.getY() - cell.getY()) < 0.6 && p.onGround()) {
					i[0]++;
					stuck[0] = 0;
					return false;
				}
				if (p.onGround()) {
					// mine whatever is in the way of the next step (planned by digPathTo)
					BlockPos here = p.blockPosition();
					for (BlockPos b : new BlockPos[] {here.above(2), cell.above(2), cell.above(), cell}) {
						boolean needed = b.equals(cell) || b.equals(cell.above())
								|| b.equals(here.above(2)) && cell.getY() > here.getY()
								|| b.equals(cell.above(2)) && cell.getY() < here.getY();
						if (!needed || passable(b)) continue;
						if (!diggable(b)) break;
						mc.options.keyUp.setDown(false);
						if (!Inv.hold(mc, Inv.PICKAXE, TOOL_HOTBAR)) Inv.holdHarmless(mc);
						lookAt(p, Vec3.atCenterOf(b));
						mc.gameMode.continueDestroyBlock(b, Direction.UP);
						Compat.swing(p);
						stuck[0] = 0;
						return false;
					}
				}
				if (++stuck[0] > 100) {
					releaseKeys();
					abort[0] = true;
					return true;
				}
				if (last && dh < 0.6) {
					mc.options.keyUp.setDown(false);
					Vec3 v = p.getDeltaMovement();
					p.setDeltaMovement((c.x - p.getX()) * 0.35, v.y, (c.z - p.getZ()) * 0.35);
					return false;
				}
				look(p, yawTo(p.position(), c), 15);
				mc.options.keyUp.setDown(true);
				// sneak unless stepping down on purpose: a ship deck is narrow and the void is below
				mc.options.keyShift.setDown(cell.getY() >= p.getBlockY());
				if (p.onGround() && (cell.getY() > p.getBlockY() || p.horizontalCollision)) p.jumpFromGround();
				return false;
			}
		};
	}

	private Step walkTo(BlockPos cell, int limit) {
		Vec3 c = Vec3.atBottomCenterOf(cell);
		return new Timed("walking", limit) {
			@Override
			boolean run() {
				LocalPlayer p = mc.player;
				double dh = horizontal(p.position(), c);
				if (p.getY() < cell.getY() - 2.5) throw new Fail("fell off");
				if (dh < 0.6) {
					mc.options.keyUp.setDown(false);
					mc.options.keyShift.setDown(true);
					Vec3 v = p.getDeltaMovement();
					p.setDeltaMovement((c.x - p.getX()) * 0.35, v.y, (c.z - p.getZ()) * 0.35);
					if (dh < 0.15 && p.onGround()) {
						releaseKeys();
						return true;
					}
					return false;
				}
				look(p, yawTo(p.position(), c), 10);
				mc.options.keyShift.setDown(false);
				mc.options.keyUp.setDown(true);
				if (p.horizontalCollision && p.onGround()) p.jumpFromGround();
				return false;
			}
		};
	}

	private Step dig(Target tg) {
		return new Timed("digging", 1600) {
			@Override
			boolean run() {
				LocalPlayer p = mc.player;
				BlockPos feet = p.blockPosition();
				if (feet.getY() <= tg.feet.getY() && p.onGround()) {
					mc.gameMode.stopDestroyBlock();
					return true;
				}
				Vec3 c = Vec3.atBottomCenterOf(feet);
				double off = horizontal(p.position(), c);
				if (off > 0.2) {
					Vec3 v = p.getDeltaMovement();
					p.setDeltaMovement((c.x - p.getX()) * 0.35, v.y, (c.z - p.getZ()) * 0.35);
				}
				if (!p.onGround()) return false; // falling down the hole
				BlockPos below = feet.below();
				if (passable(below)) return false;
				if (below.getY() < tg.feet.getY()) throw new Fail("dug past the room");
				if (!Inv.hold(mc, Inv.PICKAXE, TOOL_HOTBAR)) Inv.holdHarmless(mc);
				look(p, p.getYRot(), 90);
				mc.gameMode.continueDestroyBlock(below, Direction.UP);
				Compat.swing(p);
				return false;
			}
		};
	}

	private Step grabElytra(Target tg) {
		int[] before = {-1};
		return new Timed("taking the elytra", 300) {
			@Override
			boolean run() {
				LocalPlayer p = mc.player;
				if (before[0] < 0) before[0] = elytrasHeld(p);
				ItemFrame f = frameAt(tg.frame);
				if (f != null && f.getItem().is(net.minecraft.world.item.Items.ELYTRA)) {
					lookAt(p, f.position());
					if (t % 6 == 1) {
						mc.gameMode.attack(p, f);
						Compat.swing(p);
					}
					return false;
				}
				if (elytrasHeld(p) > before[0]) {
					tg.taken = true;
					prog.elytras++;
					prog.save();
					return true;
				}
				ItemEntity item = nearestItem(Inv.ELYTRA, 6);
				if (item != null && Inv.freeSlots(p) == 0) {
					stop("my inventory is full and an elytra is lying next to me. Empty it (or give me an ender chest) and start me again.");
					return true;
				}
				if (item != null) {
					walkToward(p, item.position());
					return false;
				}
				if (t > 60) {
					markDone(tg, false);
					return true;
				}
				return false;
			}
		};
	}

	private int elytrasHeld(LocalPlayer p) {
		return Inv.count(p, Inv.ELYTRA) + (p.getItemBySlot(EquipmentSlot.CHEST).is(net.minecraft.world.item.Items.ELYTRA) ? 1 : 0);
	}

	private ItemEntity nearestItem(Predicate<ItemStack> what, double range) {
		LocalPlayer p = mc.player;
		ItemEntity best = null;
		for (ItemEntity e : mc.level.getEntitiesOfClass(ItemEntity.class, p.getBoundingBox().inflate(range, 2, range))) {
			if (!what.test(e.getItem())) continue;
			if (Math.abs(e.getY() - p.getY()) > 1.5) continue;
			if (!solidTop(BlockPos.containing(e.position()).below()) && !e.onGround()) continue;
			if (best == null || e.distanceToSqr(p) < best.distanceToSqr(p)) best = e;
		}
		return best;
	}

	private void walkToward(LocalPlayer p, Vec3 to) {
		look(p, yawTo(p.position(), to), 20);
		mc.options.keyUp.setDown(true);
		if (p.horizontalCollision && p.onGround()) p.jumpFromGround();
	}

	private Step fightShulkers(int limit) {
		int[] t = {0};
		return () -> {
			LocalPlayer p = mc.player;
			if (t[0]++ > limit) return true;
			Shulker best = null;
			for (Shulker s : mc.level.getEntitiesOfClass(Shulker.class, p.getBoundingBox().inflate(5))) {
				if (!s.isAlive()) continue;
				double d = Math.sqrt(s.getBoundingBox().distanceToSqr(p.getEyePosition()));
				if (d > 4.0 || !p.hasLineOfSight(s)) continue;
				if (best == null || s.distanceToSqr(p) < best.distanceToSqr(p)) best = s;
			}
			if (best == null) return true;
			status = "fighting a shulker for its shell";
			if (!Inv.hold(mc, Inv.SWORD, TOOL_HOTBAR)) Inv.hold(mc, Inv.PICKAXE, TOOL_HOTBAR);
			lookAt(p, best.getBoundingBox().getCenter());
			if (p.getAttackStrengthScale(0.5f) >= 0.95f) {
				mc.gameMode.attack(p, best);
				Compat.swing(p);
			}
			return false;
		};
	}

	private Step collect(Predicate<ItemStack> what, double range) {
		int[] t = {0};
		return () -> {
			LocalPlayer p = mc.player;
			if (t[0]++ > 200) return true;
			ItemEntity item = nearestItem(what, range);
			if (item == null) return t[0] > 10;
			walkToward(p, item.position());
			return false;
		};
	}

	// ---------------------------------------------------------------- crafting, packing, eating

	private List<Step> workshop() {
		LocalPlayer p = mc.player;
		List<Step> s = new ArrayList<>();
		if (p.getFoodData().getFoodLevel() <= 16 || (p.getHealth() < 14 && p.getFoodData().getFoodLevel() < 20)) {
			if (Inv.find(p, Inv.FOOD) >= 0) s.add(eat());
		}

		s.add(once(this::dropJunk));
		s.add(later(this::deposit));
		// only chests (and a crafting table to make them) get crafted: the player brings the sword and pickaxe
		boolean pick = false;
		boolean sword = false;
		int boxes = Inv.count(p, Inv.SHELL) / 2;
		int chests = Math.max(0, boxes - Inv.count(p, Inv.CHEST));
		boolean table = Inv.count(p, Inv.TABLE) == 0;
		int wood = Inv.count(p, Inv.PLANKS) + 4 * Inv.count(p, Inv.LOG);
		int sticksHave = Inv.count(p, Inv.STICK);
		while (true) {
			int sticks = (pick ? 2 : 0) + (sword ? 1 : 0);
			int need = (pick ? 3 : 0) + (sword ? 2 : 0) + chests * 8 + (sticks > sticksHave ? 2 : 0)
					+ (table && (pick || sword || boxes > 0) ? 4 : 0);
			if (need <= wood) break;
			if (sword) sword = false;
			else if (chests > 0) {
				chests--;
				boxes = Math.min(boxes, Inv.count(p, Inv.CHEST) + chests);
			} else if (pick) pick = false;
			else break;
		}
		boolean useTable = pick || sword || boxes > 0;
		if (useTable) {
			int sticks = (pick ? 2 : 0) + (sword ? 1 : 0);
			int planks = (pick ? 3 : 0) + (sword ? 2 : 0) + chests * 8 + (sticks > sticksHave ? 2 : 0) + (table ? 4 : 0);
			s.add(later(() -> planks(planks)));
			if (sticks > sticksHave) s.add(craft2x2(Inv.PLANKS, new int[] {1, 3}, 1, "sticks"));
			if (table) s.add(craft2x2(Inv.PLANKS, new int[] {1, 2, 3, 4}, 1, "a crafting table"));
			final boolean fPick = pick, fSword = sword;
			final int fChests = chests, fBoxes = boxes;
			s.add(later(() -> withBlock(Inv.TABLE, CraftingMenu.class, () -> {
				List<Step> in = new ArrayList<>();
				if (fPick) in.add(craft3x3(new Object[] {Inv.PLANKS, Inv.PLANKS, Inv.PLANKS, null, Inv.STICK, null, null, Inv.STICK, null}, 1, "a pickaxe"));
				if (fSword) in.add(craft3x3(new Object[] {null, Inv.PLANKS, null, null, Inv.PLANKS, null, null, Inv.STICK, null}, 1, "a sword"));
				if (fChests > 0) in.add(craft3x3(new Object[] {Inv.PLANKS, Inv.PLANKS, Inv.PLANKS, Inv.PLANKS, null, Inv.PLANKS, Inv.PLANKS, Inv.PLANKS, Inv.PLANKS}, fChests, "chests"));
				if (fBoxes > 0) in.add(craft3x3(new Object[] {null, Inv.SHELL, null, null, Inv.CHEST, null, null, Inv.SHELL, null}, fBoxes, "shulker boxes"));
				return in;
			}, false)));
		}
		s.add(later(this::pack));
		s.add(later(this::deposit));
		s.add(once(this::dropJunk));
		s.add(once(() -> {
			ItemStack worn = p.getItemBySlot(EquipmentSlot.CHEST);
			int spare = spareElytra(p);
			if (spare >= 0 && Inv.uses(worn) < 100 && Inv.uses(p.getInventory().getItem(spare)) > Inv.uses(worn) + 50) swapIntoChest(p, spare);
		}));
		return s;
	}

	/** Crafts planks from the biggest stack of logs until there are {@code want}. */
	private List<Step> planks(int want) {
		LocalPlayer p = mc.player;
		int missing = want - Inv.count(p, Inv.PLANKS);
		if (missing <= 0) return List.of();
		int biggest = 0;
		for (int i = 0; i < 36; i++) {
			ItemStack s = p.getInventory().getItem(i);
			if (Inv.LOG.test(s)) biggest = Math.max(biggest, s.getCount());
		}
		if (biggest == 0) throw new Fail("out of logs");
		int logs = Math.min(biggest, (missing + 3) / 4);
		return List.of(craft2x2(Inv.LOG, new int[] {1}, logs, "planks"), later(() -> planks(want)));
	}

	private Step eat() {
		int[] t = {0};
		int[] food = {-1};
		return () -> {
			LocalPlayer p = mc.player;
			if (food[0] < 0) food[0] = p.getFoodData().getFoodLevel();
			status = "eating";
			if (t[0]++ > 300 || Inv.find(p, Inv.FOOD) < 0) return true;
			if (p.getFoodData().getFoodLevel() >= 19 && (p.getHealth() >= 18 || p.getFoodData().getFoodLevel() >= 20)) return true;
			if (!Inv.hold(mc, Inv.FOOD, TOOL_HOTBAR)) return true;
			mc.options.keyUse.setDown(true);
			if (!p.isUsingItem()) mc.gameMode.useItem(p, InteractionHand.MAIN_HAND);
			return false;
		};
	}

	private Step craft2x2(Predicate<ItemStack> what, int[] cells, int each, String name) {
		return craft(what == null ? null : cellsOf(what, cells, 4), each, name, 4);
	}

	private Step craft3x3(Object[] pattern, int each, String name) {
		return craft(pattern, each, name, 9);
	}

	private static Object[] cellsOf(Predicate<ItemStack> what, int[] cells, int size) {
		Object[] pattern = new Object[size];
		for (int c : cells) pattern[c - 1] = what;
		return pattern;
	}

	/** Fills the open crafting grid (slots 1..size, result 0) with {@code each} of every ingredient and takes all results. */
	@SuppressWarnings("unchecked")
	private Step craft(Object[] pattern, int each, String name, int size) {
		int[] phase = {0};
		return new Timed("crafting " + name, 80) {
			@Override
			boolean run() {
				LocalPlayer p = mc.player;
				AbstractContainerMenu m = p.containerMenu;
				status = "crafting " + name;
				if (size == 4 && m != p.inventoryMenu) p.closeContainer();
				if (phase[0] == 0) {
					for (int i = 0; i < size; i++) {
						if (pattern[i] == null) continue;
						if (!Inv.fill(mc, (Predicate<ItemStack>) pattern[i], new int[] {i + 1}, each)) {
							Inv.clearGrid(mc, 1, size);
							EndBotClient.LOG.info("End Bot: not enough to craft {} (cell {}, grid {}, carried {})", name, i + 1,
									m.slots.subList(0, size + 1).stream().map(sl -> sl.getItem().toString()).toList(), m.getCarried());
							return true; // skip it, carry on with the rest
						}
					}
					phase[0] = 1;
					return false;
				}
				if (m.getSlot(0).getItem().isEmpty()) {
					if (t > 40) {
						Inv.clearGrid(mc, 1, size);
						return true; // no result: skip it
					}
					return false; // waiting for the server's result
				}
				Inv.click(mc, 0, 0, Act.QUICK_MOVE);
				Inv.clearGrid(mc, 1, size);
				return true;
			}
		};
	}

	/**
	 * Places a block (crafting table, shulker box, chest), opens it, runs {@code inside} steps,
	 * closes it, and breaks it and picks it back up unless {@code leave}.
	 */
	private List<Step> withBlock(Predicate<ItemStack> what, Class<? extends AbstractContainerMenu> menu, java.util.function.Supplier<List<Step>> inside, boolean leave) {
		BlockPos[] cell = {null};
		List<Step> s = new ArrayList<>();
		s.add(new Timed("placing a block", 40) {
			@Override
			boolean run() {
				LocalPlayer p = mc.player;
				if (cell[0] == null) {
					cell[0] = freeCell(p);
					if (cell[0] == null) throw new Fail("no room to put a block down");
					if (!Inv.hold(mc, what, TOOL_HOTBAR)) throw new Fail("missing a block to place");
					BlockPos floor = cell[0].below();
					lookAt(p, Vec3.atCenterOf(floor).add(0, 0.5, 0));
					mc.gameMode.useItemOn(p, InteractionHand.MAIN_HAND, new BlockHitResult(Vec3.atCenterOf(floor).add(0, 0.5, 0), Direction.UP, floor, false));
					Compat.swing(p);
					return false;
				}
				return !passable(cell[0]);
			}
		});
		s.add(new Timed("opening it", 60) {
			@Override
			boolean run() {
				LocalPlayer p = mc.player;
				if (menu.isInstance(p.containerMenu) && p.containerMenu != p.inventoryMenu) return true;
				if (t % 15 == 1) {
					lookAt(p, Vec3.atCenterOf(cell[0]));
					mc.gameMode.useItemOn(p, InteractionHand.MAIN_HAND, new BlockHitResult(Vec3.atCenterOf(cell[0]).add(0, 0.5, 0), Direction.UP, cell[0], false));
				}
				return false;
			}
		});
		s.add(later(inside));
		s.add(once(() -> {
			LocalPlayer p = mc.player;
			if (p.containerMenu != p.inventoryMenu) p.closeContainer();
		}));
		if (!leave) {
			s.add(breakBlock(() -> cell[0]));
			s.add(waitTicks(8));
			s.add(collect(what.or(Inv.BOX), 4));
		}
		return s;
	}

	private Step breakBlock(java.util.function.Supplier<BlockPos> where) {
		return new Timed("breaking a block", 400) {
			@Override
			boolean run() {
				LocalPlayer p = mc.player;
				BlockPos pos = where.get();
				if (passable(pos)) {
					mc.gameMode.stopDestroyBlock();
					return true;
				}
				BlockState st = mc.level.getBlockState(pos);
				if (st.is(net.minecraft.world.level.block.Blocks.ENDER_CHEST)) {
					if (!Inv.hold(mc, SILK_PICK, TOOL_HOTBAR)) throw new Fail("no silk touch pickaxe for the ender chest");
				} else if (Inv.isBox(new ItemStack(st.getBlock().asItem()))) {
					if (!Inv.hold(mc, Inv.PICKAXE, TOOL_HOTBAR)) Inv.holdHarmless(mc);
				} else {
					Inv.holdHarmless(mc);
				}
				lookAt(p, Vec3.atCenterOf(pos));
				mc.gameMode.continueDestroyBlock(pos, Direction.UP);
				Compat.swing(p);
				return false;
			}
		};
	}

	/** An empty spot next to the player, on a solid floor, with room above it to open a box. */
	private BlockPos freeCell(LocalPlayer p) {
		BlockPos feet = p.blockPosition();
		List<BlockPos> cells = new ArrayList<>();
		for (int dy = 0; dy >= -1; dy--) {
			for (int dx = -2; dx <= 2; dx++) {
				for (int dz = -2; dz <= 2; dz++) {
					BlockPos c = feet.offset(dx, dy, dz);
					if (dx == 0 && dz == 0) continue;
					if (!passable(c) || !passable(c.above()) || !solidTop(c.below())) continue;
					if (new AABB(c).intersects(p.getBoundingBox())) continue;
					if (Vec3.atCenterOf(c).distanceTo(p.getEyePosition()) > 4.0) continue;
					cells.add(c);
				}
			}
		}
		cells.sort(Comparator.comparingDouble(c -> c.distToCenterSqr(p.position())));
		return cells.isEmpty() ? null : cells.get(0);
	}

	/** Loose elytras (all but the best spare) go into shulker boxes that have room. */
	private List<Step> pack() {
		LocalPlayer p = mc.player;
		int spare = spareElytra(p);
		int loose = 0;
		for (int i = 0; i < 36; i++) if (i != spare && p.getInventory().getItem(i).is(net.minecraft.world.item.Items.ELYTRA)) loose++;
		if (loose == 0) return List.of();
		int box = -1;
		for (int i = 0; i < 36; i++) {
			ItemStack s = p.getInventory().getItem(i);
			if (Inv.isBox(s) && Inv.boxUsed(s) < 27 && (box < 0 || Inv.boxUsed(s) > Inv.boxUsed(p.getInventory().getItem(box)))) box = i;
		}
		if (box < 0) return List.of();
		ItemStack chosen = p.getInventory().getItem(box);
		List<Step> s = new ArrayList<>();
		s.add(say("packing elytras into a shulker box"));
		s.addAll(withBlock(st -> ItemStack.isSameItemSameComponents(st, chosen), ShulkerBoxMenu.class, () -> List.of(once(() -> {
			LocalPlayer pl = mc.player;
			int keep = spareElytra(pl);
			for (Slot slot : pl.containerMenu.slots) {
				if (slot.container == pl.getInventory() && slot.getContainerSlot() != keep && slot.getItem().is(net.minecraft.world.item.Items.ELYTRA)) {
					Inv.click(mc, slot.index, 0, Act.QUICK_MOVE);
				}
			}
		})), false));
		// more loose elytras than one box takes: go again
		s.add(later(this::pack));
		return s;
	}

	/** Full boxes go into an ender chest when the inventory gets tight. */
	private List<Step> deposit() {
		LocalPlayer p = mc.player;
		int full = 0;
		for (int i = 0; i < 36; i++) if (Inv.boxHasElytra(p.getInventory().getItem(i)) && Inv.boxUsed(p.getInventory().getItem(i)) >= 27) full++;
		// a full inventory only stops the bot when an elytra can't be picked up (see queueLoot)
		if (Inv.freeSlots(p) >= 4 || full == 0 || Inv.find(p, Inv.ENDER_CHEST) < 0) return List.of();
		final boolean pickUp = Inv.find(p, SILK_PICK) >= 0; // without silk touch it would only drop obsidian
		List<Step> s = new ArrayList<>();
		s.add(say("putting full shulker boxes in the ender chest"));
		s.addAll(withBlock(Inv.ENDER_CHEST, ChestMenu.class, () -> List.of(once(() -> {
			LocalPlayer pl = mc.player;
			for (Slot slot : pl.containerMenu.slots) {
				ItemStack it = slot.getItem();
				if (slot.container == pl.getInventory() && Inv.boxHasElytra(it) && Inv.boxUsed(it) >= 27) {
					Inv.click(mc, slot.index, 0, Act.QUICK_MOVE);
				}
			}
		})), !pickUp));
		return s;
	}

	private static final Predicate<ItemStack> SILK_PICK = st -> st.is(net.minecraft.tags.ItemTags.PICKAXES)
			&& st.getEnchantments().keySet().stream().anyMatch(h -> h.is(Enchantments.SILK_TOUCH));

	/** Throws away what the bot picked up by accident (blocks it dug, ship loot it walked over). */
	private void dropJunk() {
		LocalPlayer p = mc.player;
		if (p.containerMenu != p.inventoryMenu) return;
		for (int i = 0; i < 36; i++) {
			ItemStack s = p.getInventory().getItem(i);
			if (s.isEmpty() || keep(s)) continue;
			int slot = Inv.menuSlot(p, p.inventoryMenu, i);
			if (slot >= 0) Inv.click(mc, slot, 1, Act.THROW);
		}
	}

	private boolean keep(ItemStack s) {
		if (EndBotClient.startItems.contains(s.getItem())) return true;
		// never throw gear: armor, tools, weapons, shields, anything enchanted or wearable, totems
		if (s.isDamageableItem() || s.isEnchanted() || s.has(net.minecraft.core.component.DataComponents.EQUIPPABLE)
				|| s.is(net.minecraft.world.item.Items.TOTEM_OF_UNDYING) || s.is(net.minecraft.world.item.Items.DRAGON_HEAD)) return true;
		return Inv.ELYTRA.test(s) || Inv.ROCKET.test(s) || Inv.FOOD.test(s) || Inv.LOG.test(s) || Inv.PLANKS.test(s)
				|| Inv.STICK.test(s) || Inv.SHELL.test(s) || Inv.CHEST.test(s) || Inv.TABLE.test(s) || Inv.ENDER_CHEST.test(s)
				|| Inv.PICKAXE.test(s) || Inv.SWORD.test(s) || Inv.BOX.test(s) || s.has(net.minecraft.core.component.DataComponents.CUSTOM_NAME);
	}

	// ---------------------------------------------------------------- looking and keys

	private void releaseKeys() {
		mc.options.keyUp.setDown(false);
		mc.options.keyJump.setDown(false);
		mc.options.keyUse.setDown(false);
		mc.options.keyShift.setDown(false);
	}

	private static double clamp(double v, double lo, double hi) {
		return Math.max(lo, Math.min(hi, v));
	}

	private static float clamp(float v, float lo, float hi) {
		return Math.max(lo, Math.min(hi, v));
	}

	private static double horizontal(Vec3 a, Vec3 b) {
		double dx = a.x - b.x, dz = a.z - b.z;
		return Math.sqrt(dx * dx + dz * dz);
	}

	private static float yawTo(Vec3 from, Vec3 to) {
		return (float) (Math.toDegrees(Math.atan2(to.z - from.z, to.x - from.x)) - 90);
	}

	private static float headingTo(LocalPlayer p, Vec3 to) {
		return Math.abs(Mth.wrapDegrees(yawTo(p.position(), to) - p.getYRot()));
	}

	private void lookAt(LocalPlayer p, Vec3 at) {
		Vec3 eye = p.getEyePosition();
		double dh = horizontal(eye, at);
		float pitch = (float) -Math.toDegrees(Math.atan2(at.y - eye.y, dh));
		look(p, yawTo(eye, at), pitch);
	}

	/** Turns at most 25 degrees a tick, so flying stays smooth. */
	private void look(LocalPlayer p, float yaw, float pitch) {
		look(p, yaw, pitch, 25);
	}

	private void look(LocalPlayer p, float yaw, float pitch, float maxTurn) {
		float dy = clamp(Mth.wrapDegrees(yaw - p.getYRot()), -maxTurn, maxTurn);
		float dp = clamp(pitch - p.getXRot(), -25, 25);
		p.setYRot(p.getYRot() + dy);
		p.setXRot(clamp(p.getXRot() + dp, -90, 90));
		p.yHeadRot = p.getYRot();
		dontStare(p);
	}

	/**
	 * Endermen attack whoever looks them in the eyes (within a few degrees). Nudges the view
	 * up or down when it would.
	 */
	private void dontStare(LocalPlayer p) {
		for (Entity e : mc.level.getEntitiesOfClass(Entity.class, p.getBoundingBox().inflate(64), Compat::isEnderman)) {
			Vec3 view = p.getViewVector(1f);
			Vec3 to = new Vec3(e.getX() - p.getX(), e.getEyeY() - p.getEyeY(), e.getZ() - p.getZ());
			double d = to.length();
			if (d < 0.5 || view.dot(to.normalize()) <= 1 - 0.12 / d - 0.002) continue;
			if (!p.hasLineOfSight(e)) continue;
			p.setXRot(clamp(p.getXRot() + (to.y > 0 ? 12f : -12f), -90f, 90f));
		}
	}

	/** An enderman near enough to matter that is angry (at us: the only player the bot knows about). */
	private boolean angryEnderman(LocalPlayer p) {
		for (Entity e : mc.level.getEntitiesOfClass(Entity.class, p.getBoundingBox().inflate(28), Compat::isEnderman)) {
			if (e.isAlive() && Compat.endermanAngry(e)) return true;
		}
		return false;
	}
}
