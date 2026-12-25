# ReplayPOV

Fabric client-side companion mod for multi-POV [ReplayMod](https://www.replaymod.com/) recordings (Minecraft **26.3**, Java 25).

## Features

- **Per-Player HUD Routing**: Listens on `replaypov:routed` (and `mcprhud:routed`), caches stateful HUD/inventory/boss-bar packets per player UUID, and switches them dynamically based on the currently spectated player (`Minecraft#getCameraEntity`).
- **Sound Isolation**: Restricts player-bound sounds/BGM to the spectated player and filters distant high-volume positional sounds.
- **Sky Clock Stabilization**: Prevents conflicting per-zone `SetTime` packets from spinning the sun/moon.
- **Chat Deduplication**: Displays multi-POV `PlayerChat` packets cleanly without `globalIndex` disconnects or duplicates.
- **Scoreboard Safety**: Prevents `removePlayerFromTeam` protocol disconnects when merging multi-POV replays.
- **ReplayMod-Only**: Automatically inactive during normal singleplayer/multiplayer gameplay.

## Requirements

- Minecraft `26.3`
- Fabric Loader `>= 0.18.0`
- Fabric API
- ReplayMod `26.3`

## Build

```bash
./gradlew build
```

The built JAR is output to `build/libs/`.

## Optional Config (`config/replay-pov.json`)

To clear third-party client HUD singletons when switching spectated players or returning to free-cam, add entries to `externalHudClearHooks`:

```json
{
  "externalHudClearHooks": [
    {
      "className": "com.example.mod.CustomHud",
      "instanceField": "INSTANCE",
      "clearMethod": "clear"
    }
  ]
}
```
