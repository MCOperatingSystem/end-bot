For **Minecraft 1.21.11, 26.1, 26.1.1, 26.1.2, 26.2, 26.3 and 26.4** (Fabric). Each jar is named after the Minecraft version it's for: `end-bot-VERSION+MINECRAFT-fabric.jar`. On MC OS, the launcher installs the right one by itself.

Flies through the End on its own and collects every elytra it finds.

- Stand in the End with **an elytra, firework rockets, logs and food** (plus your own sword and pickaxe if you want it to fight shulkers and dig faster), then press **O** (or `/endbot start`, or Start in the settings). Leave a few inventory slots empty for what it finds
- It flies square lanes around the End, further out every round, toward the world border, and goes for every **item frame holding an elytra** it sees (End ships)
- It lands on the ship's deck right above the elytra, digs down into the room, takes the elytra, and kills the shulkers it can reach for their shells
- From your logs it crafts chests and, with the shells, **shulker boxes**, and packs the elytras into them. Full boxes go into an **ender chest** if you give it one (with a silk touch pickaxe it takes the ender chest back with it, otherwise it leaves it on the ship)
- It eats when hungry, flies off to heal when hurt, never looks endermen in the eyes and waits in the air when one gets angry, and switches to a fresh elytra when the worn one wears out
- It remembers where it got to in every world: start it again and it carries on. When rockets run low or the inventory is full it lands and tells you why
- `/endbot` (or the Mod Menu button) shows progress and lets you change the flying height or start over

**Requires:** Fabric Loader 0.20.1+, Fabric API, Java 21 (1.21.11) or 25 (26.x). Mod Menu is optional.
