# Changelog

## 1.23.0+mc26.3
- Panoramas can be edited like normal shots, right inside the sphere: the editor (E) opens on the view
  you are looking at, every tool draws there and stays put on the sphere when you look around. Look
  around with the middle mouse button, Space+drag or the Move tool on empty space, zoom with the wheel;
  the "Edited views" pills jump back to a view you drew in, so its edits can be changed again. Crop,
  filter and spotlight are left out (they only make sense on a flat image). Works for panorama shots and
  for the 360° panorama attached to a normal shot.
- Outlines on panoramas: new panoramas get a mask like normal shots (all six directions), so players,
  mobs, items, blocks and sign texts can be outlined on the sphere; clicking a chip of something out of
  sight turns the view to it. An attached panorama lists everything it saw around you while it is shown.
- Opening the panorama of a shot ("shot + 360°") is animated: the camera pulls back out of the photo
  into the sphere, and flies back into the photo when you switch back.

## 1.22.1+mc26.3
- Fixed: no screenshots got saved (F2, auto, players) for minutes after opening the gallery for the first
  time on 1.20+. Moving old balance shots to their own type rewrote a folder's whole metadata file once per
  shot, and new shots waited in line behind it. Now it's one write per folder; it runs once more to finish
  the shots a cut-off first run left as "fan".

## 1.22.0+mc26.3
- The main menu button now has its own place, separate from the pause menu one (settings → "Main menu
  button: place"): drag it anywhere over the title screen, or press Default to put it back next to the
  accessibility button.

## 1.21.0+mc26.3
- Panorama per shot type (settings, "Panoramas"): off, shot + 360°, or 360° only, separately for auto,
  new players, fans, balance, advancements and F2. "Shot + 360°" saves the normal shot of your view and a
  panorama of the same moment as one gallery entry: the viewer opens the normal shot, the globe button (P)
  switches to the panorama, where a gold frame shows what you were looking at (frame button / R toggles it).
- Pause menu gallery button: by default a preview of your latest shot in the top right corner, or a plain
  icon button. Look, size and position are set in a small editor (settings → "Gallery button: look and
  place"): drag it over the real pause menu, mouse wheel for size, arrow keys to nudge, panorama button
  on / off.

## 1.20.0+mc26.3
- Every hotkey can be changed in the mod settings (section "Hotkeys"): in-game keys (gallery, panorama,
  vanilla screenshot, auto on/off, copy / share last) and the keys of the gallery, viewer, editor, players
  and profile screens, with Ctrl / Shift / Alt. Clashes are shown in red; right click resets a key,
  Backspace unbinds. Button tooltips show the current key.
- Buttons for what was keyboard only and keys for what was mouse only: copy button on gallery tiles,
  clickable zoom pill and panorama compass (reset), editor save and 1:1 zoom buttons; new keys for open
  file / folder, note, waypoint, sort, type tabs, players sort, profile fan / shots, editor share / clear.
- Pause menu: the gallery button (and a new panorama button) no longer go into vanilla's icon row, which
  pushed it under other mods' buttons; they take the first free spot and move if another mod's button
  lands on them.
- Shots of players under the median are their own type "Balance" (filter tab, `type:balance`,
  `_balance` files, tags `balance:<nick>`), no longer mixed with fan shots. Earlier balance shots are
  moved over once (fan shots since 1.17 whose players aren't on the fan list).

## 1.19.0+mc26.3
- 360° panoramas. The panorama key (F7 by default) takes one: the world is rendered in all six directions
  between two frames (no HUD, hand, bobbing or fire overlay) and stitched into a 2:1 equirectangular PNG
  with Photo Sphere metadata, so Google Photos and 360° viewers show it as a sphere. Files end in `_360`.
- Settings section "360° panoramas": automatic shots as panoramas (off / interval only / all automatic),
  F2 takes panoramas, panorama size (2048 to 8192 wide).
- Viewer: panoramas open as a sphere: drag to look around, wheel to zoom, double click for the view the
  player had; compass with the world direction, mini map of the whole panorama (click to jump). P switches
  to the flat image.
- Panorama to normal shot: S (or the viewfinder button) saves the current view as a normal screenshot next
  to the panorama, with only the players actually in that view; Shift+S replaces the panorama with it.
- Scene analysis looks in all six directions, so a panorama is searchable by everything around you.
  Search: `360` / `панорама`. Gallery tiles show a 360° badge and a normal view as the thumbnail.

## 1.18.0+mc26.3
- Balance: known players you have fewer shots of than the median (counted over all screenshots of every
  instance, at least 2) get shot again when well in view. Own pause per player (default 10 minutes) and a
  cap of 20 such shots per hour; a crowd still gets one shared shot. Settings section "Balance".
- Players list: the median shows as a small yellow line on the bars, plus a fourth stat and a tooltip line.

## 1.17.0+mc26.3
- Fan list: players you mark with the star on their profile get a shot every time they are well in view,
  not just on the first meeting. Each fan gets at most one shot per pause (Settings, default 10 minutes,
  remembered across sessions), so turning around doesn't pile up photos. New "Fan" shot type, filter and
  search (`type:fan`, tag `fan:<nick>`).

## 1.16.1+mc26.3
- /find: the answer ("в сети на сервере ..." / "не в сети") is picked out from join notices and chat that
  mention the nick; offline is shown grey, online green.

## 1.16.0+mc26.3
- PepeLand: opening a player's profile runs `/find <nick>` (only while you are on pepeland.net and
  the player was seen there) and shows the server's answer (their world, or offline) in the profile.
  Answers go to the game log and to `screenshots/.smartshots-find.log`.

## 1.15.1+mc26.3
- Before/after is no longer limited to two shots: every shot from the same place is a slice of the
  image with its own draggable divider; click timeline thumbnails to add or remove shots.

## 1.15.0+mc26.3
- Profile shot list shows the gear as icons next to each sighting (purple dot: enchanted, cyan dot: trim),
  so you can see how a player's look changed over time.
- Gallery: export button next to the search. Everything currently shown (any search) is copied with its
  metadata into `screenshots/exports/<query>-<time>/` and the folder opens.
- Viewer: "same place over time" (clock button, T). Shots from about the same spot and view direction
  (8 blocks, 35 degrees) open in a before/after slider with a timeline.

## 1.14.0+mc26.3
- Shots now store each player's visible gear: armor (with trims and whether it glows enchanted, never
  which enchantments) and both hand items (also marked enchanted or not). Shown in the player tooltips
  in the viewer and in the profile shot list. Old shots simply have no armor data.

## 1.13.0+mc26.3
- Middle click on another player in the world (aim at them, up to 96 blocks, not through walls) opens
  their profile instead of picking. Can be turned off in Settings.
- Viewer: middle click on a player on the image opens their profile.

## 1.12.0+mc26.3
- Player profile: click a player on the Players screen (or type a nickname and press Enter; RMB on a
  player chip in the viewer). Left: name, when and where they were last seen (server, world, dimension,
  biome, coordinates, the shot itself) and their skin in 3D (drag to turn). Right: a dashboard with
  totals, time of day and weekday charts, servers and worlds, dimensions, biomes, shot types, items in
  their hands, who they are often seen with, places with coordinates, chat mentions and every sighting.
- New shots store each visible player's own coordinates and the items in their main and off hand; the
  viewer lists them under the players (click opens the profile). Older shots fall back to the camera
  position (marked with ≈).
- Players screen: click opens the profile, Shift+click shows their shots in the gallery.

## 1.11.1+mc26.3
- Public release: released into the public domain (Unlicense), README, links to the GitHub repository in the mod info.

## 1.11.0+mc26.3
- Players screen (person button in the gallery): how many players you have met in total, how many are on
  your shots, and a ranking of who got on your screenshots most / least often. Search, sort, click a player
  to see their shots.
- Viewer info panel: long lists (players, mobs, items, blocks, tags) are collapsed to two rows with an
  "N more" chip that expands them; section titles show how many things there are.
- Xaero: screenshots no longer put waypoints on the map by themselves. The viewer has a button that adds a
  normal (saved) Xaero waypoint where the shot was taken.
- The PepeLand lobby is excluded from new-player detection by default (can be turned back on in Settings).
- Removed the movement / inventory log.

## 1.10.3+mc26.3
- Auto shots are taken on round wall-clock times (every 10 min: 19:10, 19:20...; every 5 min: 19:05, 19:10...).
  Boundaries missed during a pause/menu/unfocus collapse into one shot when you're back.

## 1.10.2+mc26.3
- Auto shots now run on real time: every N real minutes. If a menu is open, the game is paused or the window
  is unfocused when it's due, the shot is taken right as you're back in the game.

## 1.10.1+mc26.3
- Fix: highlighting found nothing (or only a few stray lines) on shots taken with chunk borders (F3+G) or
  other debug overlays on: their pass clears the depth buffer, so the mask is now read just before it.
- Viewer: chips of things not visible on the shot (e.g. a met player behind you) are dimmed and explain
  why clicking them doesn't highlight anything.

## 1.10.0+mc26.3
- New-player detection can be switched off per place: in Settings (while in a world) ignore the current
  sub-world (e.g. a server lobby) or the whole server / world. Nothing is shot or remembered there.

## 1.9.2+mc26.3
- Fix: crash (ConcurrentModificationException) when opening the viewer with a named-entity chip; icon cache no longer
  uses computeIfAbsent with a recursive lookup.

## 1.9.1+mc26.3
- Fix: the gallery stayed on "Loading…" forever when opened from the main menu (item names need a loaded
  world in 26.3); a failed scan now shows an error instead of loading forever.
- Settings: descriptions wrap onto more lines instead of being cut off; segmented choices no longer cover them.
- Settings: sliders follow the mouse on the track (clicking the title no longer changes the value), all tracks
  line up, discrete sliders show notches.

## 1.9.0+mc26.3
- Chat on screenshots is remembered (the messages visible at that moment) and searchable: plain search or
  `chat:` / `чат:`; shown in the viewer's info panel ("Chat").
- Editor: stickers — any item (blocks as small 3D cubes), mob (spawn egg) or player head, from this shot or from
  the whole game; resource packs apply.
- Editor: caption from a template ({date} {time} {x} {y} {z} {world} {dimension} {biome} {player}) in any corner.
- Editor: filters — brightness, contrast, saturation, warmth, vignette, black and white, sepia (removable like
  every other edit).
- Xaero's Minimap / World Map: screenshots of the current world appear as waypoints (temporary, not written to
  Xaero's waypoint files; favorites, advancements and meetings in their own colors); "Show on Xaero's map" (M) in
  the viewer opens the world map at the shot.

## 1.8.0+mc26.3
- Inventory log writes items in full, in the game's own item format: every component, including the contents of
  shulker boxes and bundles (nested), enchantments, lore, custom data, trims, potions; plus durability left.
- The ender chest is logged while it is open (on opening and on every change).

## 1.7.0+mc26.3
- Inventory log next to the movement log (`<session>.inventory.jsonl`): full snapshots at the start, every 5 minutes
  and on death / respawn / dimension change / teleport / leave, plus every change (slots with item, count,
  durability, name, enchantments, and the net gain or loss per item) with time and position.
- Movement log: new `held` column (item in the main hand).

## 1.6.0+mc26.3
- Screenshot editor (E or the pencil in the viewer): pen, highlighter, line, arrow, rectangle, ellipse, text
  (with optional background), numbered markers, blur, pixelate, spotlight, crop, move and eraser; colors, sizes,
  undo/redo, zoom and pan. Changes are written into the PNG right away, but the original is kept, so any edit can
  be erased, moved or undone later (also in another session). Text on shots is searchable.
- Share: upload a shot (catbox.moe, Litterbox, 0x0.st or a custom ShareX-style service) and copy the link; the
  link is reused while the shot is unchanged. "Upload last screenshot" key (unbound by default).
- After F2: optionally upload every shot, and copy the image, the file or the link to the clipboard.
- Edited shots are skipped by the archiver.
- Movement log (on by default, separate from screenshots): position, dimension, world/server, speed, way of moving
  (walk/sprint/swim/elytra/ride...), health, biome, weather and events (join, leave, death, teleport, dimension
  change, pause) with exact timestamps, one CSV per session in `movement-log/`.

## 1.5.0+mc26.3
- Copy a screenshot as an image to the system clipboard: copy button / Ctrl+C in the viewer, Ctrl+C on the
  hovered tile in the gallery, and a "Copy last screenshot" key (unbound by default). Uses wl-copy / xclip on
  Linux, PowerShell on Windows, osascript on macOS.
- Search: /regex/ is advertised in the search hint, works while typing (closing slash optional), turns the
  box red when invalid, doesn't trigger autocomplete; ids match with and without "minecraft:".

## 1.4.0+mc26.3
- Mobs renamed with a name tag get their own chip in the viewer ("Mobs" section) and can be highlighted
  one by one; new `named` metadata field and `n:` mask key (new shots).
- Viewer side panel: click only highlights on this shot; Shift+click searches all shots (RMB on chips no
  longer searches; on the image RMB or Shift+click still do).
- Fixed dropped items (e.g. arrows) being outlined together with the grass around them (new shots).

## 1.3.1+mc26.3
- Viewer: hovering the image or a chip no longer previews outlines or shows the pick card; things are
  highlighted only on click.

## 1.3.0+mc26.3
- Player names keep the server's TAB styling (colors, gradients, prefixes, badges) in the viewer and tooltips;
  missing custom glyphs fall back gracefully. Visible name text is searchable.

## 1.2.0+mc26.3
- "First meeting" shot: one screenshot when you see new players for the first time (well framed, batched,
  cooldown); met players remembered globally across worlds, servers and launcher instances.
- Gallery shows screenshots from other Prism Launcher instances ("Other instances"), deduplicated.
- Leaves count as see-through: blocks and mobs behind leaves are listed and highlightable.
- New-player badge, filter and search (type:new_player, met:<nick>).

## 1.1.0+mc26.3 (fixes)
- Fixed black screenshots (GL read framebuffer left without color after the depth readback).
- Block counts on block chips; blocks behind glass/ice/water; blocks listed right after the shot.

## 1.1.0+mc26.3
- Highlight blocks, mobs, players, items and signs on a shot with real silhouette outlines (hover / click,
  baked into the PNG, removable); pick objects right on the image; right click searches.
- Info panel: separate Players / Entities / Items / Blocks sections with real icons (resource-pack aware).
- Items on the ground and in item frames as a category; local player listed by nickname (no "Me").
- Invisible auto shots without notifications; auto shots hidden in the gallery by default.
- Freecam / Legacy Freecam detection with a "Freecam" label.
- Preview-only notification with configurable size and display time.
- Separate resolution for normal and auto shots, archiving of old shots.
- Square gallery button in the pause menu.

## 1.0.0+mc26.3
- First version.
