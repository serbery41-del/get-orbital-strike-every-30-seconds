## Experimental server-side prototype

This is a separate mod from Orbital TNT Cannon Survival and is not feature-complete. Vanilla clients do not need to install it.

### WARNING: destructive landmark command

`/null landmark spawn` **deletes or replaces every block**, including buildings, chests, and their contents, in a **348 × 226 × 348 block volume** near the command's location. Its center is approximately 200 blocks ahead, aligned to chunks. It can generate or load chunks and cause significant lag. **Back up your world before using it.** `/null landmark cancel` stops future placement but does not undo damage, and a server shutdown leaves a partial build. Other entities are not removed and may be harmed.

The capital uses the user-provided schematic, with dark blocks changed to blue-toned blocks and the lowest terrain layers removed. Not every cave has been visually verified as removed. Source entities and block-entity data, including chest contents and sign text, are not copied. The complete structure was built in a disposable server test, but has not been visually inspected in-game. If the server pauses when empty, the build pauses too.

### Requirements

- Minecraft Java 1.21.11 and Java 21
- Fabric Loader 0.19.5 or newer and Fabric API 0.141.4+1.21.11 or newer
- VexBot **3.2.0+mc1.21.11**, Orbital+ **1.4.0+1.21.11**, and Unstable Generation **1.0.7**; these are not bundled.

### Available features

- `/null anvil` constructs a decorative cannon; `/null anvil rod` gives a marked rod that fires falling anvils where aimed.
- `/null totem` gives a marked vanilla totem with Curse of Vanishing.
- `/null count`, `/null guards enabled`, `/null reload`, and `/null status` configure or report guard settings.

### Not implemented

NULL guard spawning, combat and potion support, totem-pop effects, the orbital pearl, landmark capture, and VexBot landmark AI. The cannon structure is not linked to its rod. The guard settings do not spawn guards yet.
