# ReplayPOV

Fabric client-side companion mod for multi-POV [ReplayMod](https://www.replaymod.com/) recordings (Minecraft **26.3**, Java 25).

## Features

- **Per-Player HUD & Screen Routing**: Routes HUD, hotbar, health, boss bars, and open container/shop/dialogue screens (`replaypov:routed` / `mcprhud:routed`) based on the spectated player. Press **K** (rebindable) to toggle spectated popup screens on/off.
- **Sound Isolation**: Restricts player-bound sounds/BGM to the spectated player and filters distant loud sounds.
- **Sky Clock Stabilization**: Prevents conflicting per-zone `SetTime` packets from spinning the sun/moon.
- **Chat Deduplication**: Displays multi-POV `PlayerChat` packets without `globalIndex` disconnects or duplicates.
- **Scoreboard Safety**: Prevents `removePlayerFromTeam` disconnects in merged replays.
- **ReplayMod-Only**: Automatically inactive during normal gameplay.

## Requirements

Minecraft `26.3` · Fabric Loader `>= 0.18.0` · Fabric API · ReplayMod `26.3`

## Build

```bash
./gradlew build
```

## Optional Config (`config/replay-pov.json`)

```json
{
  "showSpectatedScreens": true,
  "externalHudClearHooks": [
    {
      "className": "com.example.mod.CustomHud",
      "instanceField": "INSTANCE",
      "clearMethod": "clear"
    }
  ]
}
```
