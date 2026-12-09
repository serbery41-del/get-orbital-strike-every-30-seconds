# Session Token Manager

A separate **client-only**, experimental Fabric mod for **Minecraft Java 26.2** (the release is named 26.2, not 1.26.2). Requires Java 25, Fabric Loader 0.19.5+, and Fabric API for 26.2. No server mod or gameplay cheats. Build with `cd session-manager && ./gradlew build`; the mod JAR is `build/libs/session-manager-0.1.0.jar` (not the sources JAR).

## Use

Open **Session Tokens** at the top-left of Multiplayer, or press **N** in-game (configurable in Controls). Paste a **Minecraft Services access token**, not a Microsoft OAuth or Xbox token. The optional Microsoft refresh token is stored only: it is **not** exchanged or renewed. Save to `<game directory>/mods-config/session_config.json`; Load restores fields, Clear removes this file, and Test validates the typed access token off-thread. The screen shows the result; when in a world, it also appears in local chat. You can open the screen to see a startup warning. The documented authenticated profile endpoint is `https://api.minecraftservices.com/minecraft/profile`, not the requested `/me`; only this fixed HTTPS endpoint receives the bearer token, without following redirects. It returns a profile, so accounts with no Minecraft profile may receive a 404. Network failure does not mean a token is invalid.

Export writes the **current fields** to `mods-config/session_export.json`, without overwriting an existing export. To import, place a matching JSON at that exact path and click Import; this only populates the fields, then click Save to persist. Clear does **not** remove exports, revoke the credential, or immediately log out an active session. Delete backups separately. Restart normally to restore your launcher's session.

On startup, the mod validates a stored token, obtains its profile, and attempts to apply the account before joining a world. If validation finishes after a different screen has opened or a world has been entered, it skips the swap for safety; restart and wait on the title screen. Authentication-related services are recreated, but this is experimental: cached Realms or other third-party mod state may not switch correctly, and signed-chat/online-server compatibility needs real-account testing. It does not auto-refresh. A 401 warns to update the token; a 403 is reported separately. When a JWT contains an `exp` claim, a near-expiry warning is shown at startup/test and once during play when applicable; the unverified claim is just a hint, not proof of validity.

## Security

**The two fields are visible on screen, and config and export files contain credentials in plaintext.** Do not stream, screenshot, commit, or share them. Anyone with access to these files can use the account credentials. Where supported, newly written files are owner-readable/writable only; Windows and non-POSIX systems may rely on directory ACLs. The mod never logs tokens, never sends refresh tokens, and never sends tokens to a server you join. Delete both local files and any backups when finished; use Microsoft account security controls to revoke a compromised credential. Avoid third-party builds and obtain tokens only through a trusted launcher/authorized flow.

## Tests and limitations

`./gradlew test` checks JSON save/load/clear/export, checks the names and types of mixin targets against Minecraft 26.2, and uses a local HTTP server to test profile parsing and status handling. It does not test actual Mojang login, real credentials, HUD/chat appearance, mixin application, or joining an authenticated server. The UI, runtime mixin compatibility, and session swap need a real 26.2 client test; validation alone does not prove multiplayer or Realms works. Uses vanilla Java HTTP for the web request; Fabric networking concerns game protocols, not arbitrary external HTTP.
