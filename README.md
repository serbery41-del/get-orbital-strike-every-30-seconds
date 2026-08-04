# Admin Voice Tools

A server-side Fabric mod adding OP-only `/mute`, `/deaf`, and `/blind` commands.

- `/mute <player>` / `/unmute <player>` — cancels the player's outgoing voice packets, so nobody can hear them speak (requires Simple Voice Chat on the server).
- `/deaf <player>` / `/undeaf <player>` — cancels sound packets sent to the player, so they can't hear anyone (requires Simple Voice Chat).
- `/blind <player>` / `/unblind <player>` — applies/removes the vanilla Blindness effect.

State is saved to `config/adminmod/state.json` and survives server restarts. Blindness is re-applied automatically on rejoin.

## Requirements

- **Java 21+**
- **Minecraft 26.1.2**
- **Fabric Loader** 0.16.10+
- **Fabric API** (matching 26.1.2)
- **Simple Voice Chat** (fabric build for 26.1.2) — only needed for `/mute` and `/deaf` to actually affect audio. `/blind` works without it. If SVC isn't installed, the mod still loads fine and logs a warning; mute/deaf commands will run but won't silence anyone.

## Building the .jar

1. Install a JDK 21 (e.g. [Eclipse Temurin 21](https://adoptium.net/)).
2. From this project's root folder, run:
   - Windows: `gradlew.bat build`
   - macOS/Linux: `./gradlew build`
   
   (If `gradlew`/`gradlew.bat` aren't present, run `gradle wrapper --gradle-version 8.8` first with a local Gradle install, then use the commands above.)
3. The first run downloads Minecraft, mappings, Fabric Loom, and dependencies — needs internet access and can take a few minutes.
4. The compiled mod will be at `build/libs/admin-mod-1.0.0.jar` (there will also be a `-sources` and `-dev` jar — you want the plain one).

## Installing on your server

1. Make sure your server is running **Fabric Loader** on **Minecraft 26.1.2**.
2. Drop these into your server's `mods/` folder:
   - `admin-mod-1.0.0.jar` (this mod)
   - `fabric-api-*.jar` (if not already present)
   - The **Fabric** build of Simple Voice Chat for 26.1.2 (optional, but needed for mute/deaf to work) — get it from Modrinth or CurseForge, "Simple Voice Chat", Fabric, version matching 26.1.2.
3. Start the server. Players do **not** need to install this mod client-side. Players **do** need the Simple Voice Chat client mod installed if you want to use voice chat at all (that's inherent to Simple Voice Chat, not this mod).
4. As an OP, run `/mute Steve`, `/deaf Steve`, `/blind Steve` (and the `/un-` versions to reverse).

## Notes / things to sanity check after building

- This was written against Simple Voice Chat API version `2.6.20` (declared in `gradle.properties` as `voicechat_api_version`). If your SVC server version uses a different API version, bump that property to match — check https://modrepo.de/minecraft/voicechat/api/overview for the current version and adjust if the build fails on the SVC dependency.
- `yarn_mappings` and `fabric_version` in `gradle.properties` are pinned to what was current for 26.1.2 at time of writing — if either fails to resolve, check https://fabricmc.net/develop/ for the exact strings for your Minecraft version.
- Permission level for all commands is vanilla OP level 2 (`AdminCommands.REQUIRED_PERMISSION_LEVEL`) — change that constant if you want a different threshold.
