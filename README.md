# MintCore (recovered)

This project was reconstructed from the compiled plugin archive in `z_jar/MintCore.zip`.
The Java files were decompiled from bytecode; this is not the original source tree and
cannot preserve the original comments, formatting, or build history.

## Requirements

- JDK 21 or newer
- Paper 1.21.11
- FancyNpcs and ProtocolLib on the server (required by `plugin.yml`)
- Other integrations such as LuckPerms, Vault, WorldGuard, and WorldEdit are optional

## Build

On Windows, run:

```powershell
.\gradlew.bat clean build
```

The plugin JAR is written to `build/libs/`. Runtime plugin dependencies are provided
by the server and are intentionally not bundled into the MintCore JAR.

The untouched compiled archive remains at `../z_jar/MintCore.zip`.

## Web console

- The shipped config enables the HTTPS relay to the MintCore Railway dashboard. Set the
  Minecraft server's private relay secret before startup. To use the local dashboard instead,
  disable `web-console.relay.enabled`; the plugin then serves `http://127.0.0.1:8765/` and
  generates an access token if `web-console.token` is empty. On first startup, older configs with
  the old empty relay URL are migrated to the configured Railway URL without replacing secrets.
- The console tab shows server logs, Minecraft chat with component colors, online players, and the
  selected player's currently open inventory. Choose a player to run a command as that player;
  otherwise commands run as the server console. Press Tab in the command field for permission-aware
  server suggestions. The sectors tab lists only configured sectors with players currently online.
  The login screen's demo preview (also available with `?preview=1`) uses sample data and disables
  all commands and controls.
- Console server controls send `/stop` and `/restart` as the server console. Start is intentionally
  disabled because this Gemhost setup has no configured host-control API; start the server in its
  hosting panel. `/restart` behavior depends on the host's restart configuration.
- The checks tab shows live cheque audit entries. The dashboard uses the bundled Minecraft Five
  Bold font from `website/assets/`.
- The catastrophe tab contains the 39 effects from the supplied Skript, with meteor shower first.
  Effects target players near the selected online player, are disabled in `SEKTORspawn`, and
  record their block changes for the panel's restore action. Restoring skips blocks changed by
  players or other systems after a disaster. Each of the 13 timed effects runs for up to 10
  minutes, with a separate stop button on its card; stopping one does not affect the others.
  At most four timed effects can run at once, and repeated high-impact effects use throttled
  intervals to avoid overwhelming the server.
- The featured tornado is listed beside the meteor shower. It spawns on the surface within 100
  blocks of the selected player, wanders briefly, then smoothly chases that player for up to 10
  minutes. Its dense, overlapping display blocks form a spinning funnel that pulls nearby players,
  mobs, and dropped items inward and damages living entities for 2 health every second. Its bottom
  stays anchored to the terrain surface, brings rain and thunderstorms, and creates strong local
  wind with recurring gust sounds. It may lift a limited number of nearby dirt, grass, wood, and
  leaf blocks; those changes can be restored. The previous weather is restored when it ends.
- Leaving `SEKTORspawn` through a sector teleport or RTP switches the player to Survival mode.
- The meteor shower also runs for up to 10 minutes, launching meteors at its existing interval.
  Its own stop button cancels only the shower and its in-flight meteors; it does not stop the
  tornado or a standalone hell meteor. Terrain restore data is retained.
- The web server binds to localhost by default. Do not expose it directly to the internet; remote
  access should use a secured HTTPS reverse proxy and a strong private token.
- For hosts without inbound HTTPS proxy support, `website/` includes a PHP relay. The plugin
  polls it over outbound HTTPS, so no public server port is opened. For Railway deployment, use
  the repository-root `Dockerfile` and follow [website/RAILWAY_SETUP.txt](website/RAILWAY_SETUP.txt).
  Set the bridge and dashboard passwords as Railway service variables; the second-factor
  password is only read from the environment and must not be stored in the repository. The
  Minecraft server's relay secret must match `MINTCORE_BRIDGE_SECRET`; set it in that server's
  private `plugins/MintCore/config.yml` or as `MINTCORE_RELAY_SECRET`. The distributable JAR
  intentionally contains no access token or relay secret.
  Relay dashboard access also requires Discord OAuth after both passwords. Configure
  `MINTCORE_DISCORD_CLIENT_ID`, `MINTCORE_DISCORD_CLIENT_SECRET`, and
  `MINTCORE_DISCORD_REDIRECT_URI`, then register the exact redirect
  `https://mintcoresite-production.up.railway.app/bridge.php?action=discord-callback`
  (or your custom domain) in Discord Developer Portal >
  OAuth2 > General. Access is limited to server `1510345407539187762` and role
  `1577359317546565774`. OAuth requests `identify` and `guilds.members.read`; no bot token is used.
  InfinityFree upload instructions remain in
  [website/INFINITYFREE_SETUP.txt](website/INFINITYFREE_SETUP.txt), but InfinityFree's JavaScript
  challenge can block the relay; use Railway if that challenge is active.

## NPC repel

- Protected FancyNpcs gently push players away within roughly two blocks; entering the NPC's
  block remains blocked.

## Password safes

- `/give-sejf` is OP-only and gives an iron-block safe item. Holding it shows a private 3x3 glass
  preview: lime when the floor is clear, red when any cell is blocked. Right-click a valid preview
  and set the safe's password in a native Minecraft dialog.
- The placed safe is a 3x3 iron platform with a gray carpet. Clicking the carpet or the center
  iron block prompts for the password; a correct password swings all iron blocks together in a
  synchronized motion into an offset 3x3 wall, with creaking sounds. Right-clicking that wall animates them
  back into the platform. Safe data and salted password hashes are stored in `plugins/MintCore/sejfy.yml`.
- Breaking safe iron blocks takes 15 completed break attempts; destroying the safe drops 71 iron
  ingots, and the carpet cannot be broken. Safe blocks are protected from explosions, fluids, and
  pistons.

## Pet wardrobe

- `/mintszafka give` opens a native Minecraft dialog (Paper Dialog API) for entering a duration
  in minutes, days, or months (one month is 30 days; maximum 10 years).
- Right-click a pet item to equip it for the item's duration. The currently equipped pet is
  returned to the inventory with its exact remaining time, including when swapping to another
  duration of the same pet.
- `/szafa` (also `/szafka` and `/garderoba`) opens the wardrobe. Its extend button opens a native
  dialog for the number of days, then shows the calculated total in a confirmation dialog.
- The extend button is paper with CustomModelData 1 and has no price lore.
- The wardrobe has a dispenser heading with separate pet and costume columns and leaves unused
  slots empty. An empty pet slot uses the red placeholder head; an empty costume slot uses a
  bright-red dyed leather chestplate. The Kocimiętka uses its configured head texture.
- Renewal prices are configured in each pet's `renewal-costs` section. Prices between configured
  day values are interpolated; values above the last tier extend its per-day rate. Kocimiętka
  defaults to 5K for one day, 25K for seven days, and 100K for thirty days.
- Pet renewal prices use the same compact, colored `$` format as `%mintcore_hajs%`.
- The upright pet head and hologram smoothly follow the owner and use a reduced display range;
  the head has an aqua (`&b`) glowing outline, and the visual is hidden in spectator mode.
  Dropped pet items show a hologram using their configured item name. Equipping and removing a
  pet play a sound.
- Unit-price lore is removed from custom GUIs and is only shown in the player inventory and
  block-container inventories.
- Pets sell for the configured base value at one day remaining, plus a proportional bonus per
  additional 30 days. The default is 120K + 500 per 30 days. Tagged costume items use the
  configured flat 120K default; the actual costume system is not implemented yet.
- Wardrobe clicks are debounced, returned pet items preserve exact time, and rarity lore is not
  duplicated.
- Costumes are not implemented yet. When added, they should visually show configurable dyed
  leather armor without replacing the player's real armor, revealing it for two seconds after a hit.
- Pet settings are copied to `plugins/MintCore/szafka/pets/kocimietka.yml`; player pet timers
  are stored atomically in `plugins/MintCore/szafka/gracze.yml`. Pet items stay in normal player
  data, which is explicitly saved when the plugin disables; replacing the JAR does not overwrite
  these files. An active pet's duration pauses when its owner leaves or the plugin shuts down, and
  resumes when the owner returns. Renewal requires Vault economy.
