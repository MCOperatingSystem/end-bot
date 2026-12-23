# End Bot

A Fabric mod that loots the elytras of the End by itself. Give it an elytra, firework rockets, logs and food (and your own sword and pickaxe, which it uses), stand in the End and press **O**. It flies lane by lane out toward the world border, lands on every End ship it sees (it looks for item frames holding an elytra), takes the dragon head off the bow, digs into the room, takes the elytra and packs them into shulker boxes it crafts from shulker shells and your logs. Full boxes go into an ender chest if it has one.

Minecraft 1.21.11 to 26.4, client side, works in singleplayer and on servers (some servers don't allow bots: check the rules).

## Using it

- **O** starts and stops it (rebind it under Controls, "End Bot")
- `/endbot start`, `/endbot stop`, `/endbot status`, `/endbot reset` (forget this world's progress), `/endbot` alone opens the settings (also the Mod Menu button)
- It saves its progress per world in `.minecraft/config/endbot/`, so starting again carries on where it stopped
- It stops by itself, landed somewhere safe, when rockets run low, its last elytra is about to break, or the inventory is full; the chat says why

A stack of rockets lasts roughly 4,000 to 6,000 blocks: bring a lot. The End out to the world border is far bigger than anyone can fly through, so the bot starts at the first ring of End cities (1,000 blocks out) and works outward, nearest ships first.

## Building

`./gradlew build` builds one jar per Minecraft version into `versions/*/build/libs/` (needs Java 25). Versions are set up in `stonecutter.properties.toml`. Every merge to `main` publishes a release with all jars and `builds.json` for the MC OS launcher.
