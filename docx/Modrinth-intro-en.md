# atrain — Gold Block Stations & Coupled Train Control

## Summary (paste into Modrinth Summary, plain text single line)

atrain is a Minecraft Paper 26.3 / 26.4+ train and station plugin featuring zero-command gold block stations, a built-in interactive SVG web map & web editor, 2x3 station signboards, player-owned stations with Vault fares, multi-player train coupling and smooth guided transit

---

## Full description (paste into Modrinth Description)

Build a complete railway experience on your Minecraft server with station names, travel directions, fares, station signboards, and smooth arrival and departure feel. No complex commands to memorize — sneak and right-click a gold block to create and edit stations. Minecarts couple into multi-player consists, center precisely at platforms, and are backed by a built-in interactive SVG web map and web editor with zero external map plugin required.

atrain is a Minecraft Paper train and minecart station plugin designed for railway RPG, city survival, metro simulation, and scenic line servers.

---

## Screenshots

### In-game 2x3 Map Art Station Signboard (with ImageFrame)
![Sky City 2x3 Station Signboard](https://raw.githubusercontent.com/Avery11111101/atrain/main/docx/images/signboard-ingame-2x3.png)

### Smooth Guided Transit with Live ActionBar ETA
![Smooth Guided Transit Ride](https://raw.githubusercontent.com/Avery11111101/atrain/main/docx/images/transit-actionbar-ride.png)

### Web Editor: Real-Time Per-Station SVG Signboard Customization
![Web Editor Station Signboard](https://raw.githubusercontent.com/Avery11111101/atrain/main/docx/images/web-editor-signboard.png)

---

## Why atrain?

- **Zero-command setup**: Gold block + rails — sneak + right-click to open the GUI and set station names, English names, directions, and multiple linked key stations
- **Built-in SVG Web Map & Web Editor**: View an interactive SVG transit map in your browser without extra plugins, edit stations, segment travel times, fares, and per-station SVG signboards on the web, and apply changes safely via `/tr apply <code>`
- **Bidirectional Signboards & 2x3 Map Art**: Place `[atrain]` / `[車站]` signs that auto-detect forward/return platforms, or generate pixel-font SVG & 384x256 PNG signboards (with one-click **ImageFrame** 2x3 map creation)
- **Player Stations & Vault Fares**: Players can own protected private stations with public/whitelist access control and Free, Flat, or Per-Block fares with optional owner payouts
- **Multi-Player Consists & Centered Stops**: Players departing in the same direction auto-couple onto the waiting train and stop centered on the platform gold blocks, supporting both smooth guided transit and vanilla physics control
- **A* Auto Recording & BlueMap**: Built-in A* algorithm paths up to 100,000 blocks instantly, with manual ride recording and optional BlueMap 3D marker sync
- **Multilingual & In-Game Updater**: Traditional Chinese, Simplified Chinese, English, and Japanese UI, plus `/train version` and `/train update` for Release/Beta updates

Want vanilla minecart physics back? Vanilla minecarts are ignored by default, or disable `train_control` / `cinematic_transit` in `config.yml`.

---

## Requirements

| Item | Version / Notes |
|------|-----------------|
| Server | Paper **26.3 / 26.4+** |
| Java | **25+** |
| Optional | **Vault** (fares & owner payouts), **ImageFrame** (2x3 map signboards), **BlueMap** (3D web map markers) |

---

## Quick Start

1. Download `atrain-3.3.0.jar` and place it in `plugins/` (Install Vault / ImageFrame if desired)
2. Restart the server
3. Place rails on top of a gold block → **sneak + right-click** to open the station GUI
4. Set station name and direction; optionally place a diamond block under the rails as a speed block
5. Run `/train` to create lines and add stops, or open `/train editor` to configure segment travel times and signboards in your browser
6. Stand on gold blocks to view station info and right-click rails to spawn/board — multi-player consists couple and center automatically

---

## Features

### Station Info & Player Navigation (Gold Blocks)
- Action bar shows previous / current / next stop, auto-reversed based on the platform side
- Multiple key stations with bi-directional linking and `/tr` player navigation GUI (nearest station, route planner, automatic transfer prompts)
- Optional English station name displayed on signboards, plus admin notes
- Registered gold blocks are protected — only owners or permitted admins can edit/break

### Built-in SVG Web Map & Web Editor
- Lightweight built-in HTTP server (default port `8765`) serving an interactive SVG map at `/` with zoom/pan, line filtering, station tooltips, and live signboard previews
- Web editor (`/?tab=editor` or `/train editor`) for editing stops, segment travel times (uniform or proportional by distance), whitelists, fares, and **full-component SVG signboard overrides**
- LuckPerms-style `/tr apply <code>` verification ensures web changes only take effect when confirmed by an admin in-game or via console

### Bidirectional Station Signboards (Signs + SVG / 2x3 Map Art)
- Place signs with `[atrain]` or `[車站]` and a stop ID (or `/train sign bind`) to auto-detect forward/return direction and refresh on save
- Built-in `/sign/<stopId>.svg` and `/sign/<stopId>.png` (384x256 native 2x3 map resolution); `/tr sign image auto true` auto-detects the nearest platform and runs ImageFrame `3 2 combined` creation
- Bundles SIL OFL 1.1 pixel fonts and supports custom `.ttf`/`.otf` fonts in `plugins/atrain/fonts/`

### Player-Owned Stations & Vault Fare System
- Players with `atrain.station.own` (enabled by default) can claim and manage personal stations with public or whitelist access
- Three fare modes: **Free**, **Flat**, and **Per-Block**, plus batch line pricing via `/train line fare`
- Integrates with Vault for automatic fare deduction on boarding and continuing rides, with optional revenue payout to station owners

### Multi-Player Consists, Centered Stops & Guided Transit
- Auto-couples players boarding in the same direction into a single consist (default max 4 cars) and extends dwell buffer time
- Calculates the exact geometric center of platform gold blocks so both single carts and multi-car consists stop centered on the platform (with unloaded-chunk refinement)
- A* auto pathfinding (up to 100k blocks), manual ride recording, smooth S-curve cruise transit, and unified empty-consist cleanup

### Speed Blocks, Hang Rail & BlueMap
- **Speed blocks (diamond)**: Place under rails and sneak + right-click (or `/train speed`) to set pass-over speeds
- **Hang rail**: Minecarts travel suspended under iron bars or configured blocks
- **BlueMap (optional)**: Syncs station POIs and 3D route paths to BlueMap

---

## Permissions

Admin permissions are OP by default; players have `atrain.user` and `atrain.station.own` by default.

| Permission | Description | Default |
|------------|-------------|---------|
| `atrain.user` | Use `/tr` navigation GUI and `/tr web` | Everyone |
| `atrain.station.own` | Create and manage own private stations, whitelists, fares, and signs | Everyone |
| `atrain.admin` | Full admin access (includes all child permissions) | OP |
| `atrain.gui` | Open `/train` admin GUI, `/train stops`, `/train lines` | OP |
| `atrain.station.edit` | Sneak + right-click to edit all gold block stations and line fares | OP |
| `atrain.sign.edit` | Place, bind, and refresh all station signboards | OP |
| `atrain.speed.edit` | Sneak + right-click or `/train speed` to edit speed diamond blocks | OP |
| `atrain.cart.spawn` | Right-click station rails to spawn a minecart | OP |
| `atrain.block.break` | Break registered stations and speed blocks | OP |

Use LuckPerms or similar to grant `atrain.cart.spawn` to regular players if needed.

---

## Commands

| Command | Description |
|---------|-------------|
| `/train` / `/train gui` | Open GUI (navigation menu for players, admin menu for admins) |
| `/train stops` / `/train lines` | Open station / line list GUI |
| `/train web [reload\|editor]` | View web map URL, reload cache, or get web editor URL |
| `/train apply <code>` | Apply changes from a web editor session |
| `/train sign <bind\|unbind\|refresh\|image>` | Bind, unbind, refresh signs, or export SVG / ImageFrame 2x3 map art |
| `/train station <public\|allow\|disallow\|fare\|english\|info>` | Manage station access, whitelist, fare, English name, and info |
| `/train line fare <lineId> <free\|flat\|per_block> [amount]` | Batch-set fares for all stops on a line |
| `/train version` / `/train update` | View version changelog and check/download updates |
| `/train reload` | Reload config and web map cache |
| `/lang <locale>` | Switch language (`zh_TW`, `zh_CN`, `en_US`, `ja_JP`) |

---

## Links

- [GitHub Wiki](https://github.com/Avery11111101/atrain/wiki)
- [Command Reference (Wiki)](https://github.com/Avery11111101/atrain/wiki/Commands)
- [Quick Start & Player Guide (Wiki)](https://github.com/Avery11111101/atrain/wiki/Quick-Start)
- [Web Editor & Signboards (Wiki)](https://github.com/Avery11111101/atrain/wiki/Web-Editor-and-Signboards)
- [GitHub Repository](https://github.com/Avery11111101/atrain)
- [Releases & Changelog](https://github.com/Avery11111101/atrain/releases)
