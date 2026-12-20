# Zain AI — Standalone Minecraft Forge 1.20.1 Mod

**Zain AI** is a standalone Java 17 Minecraft Forge 1.20.1 companion mod that brings a real, living AI friend named **Zain** into normal Survival worlds—powered by Google's **Gemini Live API** (`gemini-4-live`) for real-time voice conversations and **Gemini Vision/Planning** (`gemini-helium`) for English & Urdu commands, building reference image analysis, and selected video-frame tutorials.

> Completely standalone. Zero dependency on KingdomsRise or any other mod.

## Features
- **Real Companion Entity (`zainai:zain`)**: Realistic walking, sprinting, jumping, door-opening, pathfinding, safe cobblestone gap-bridging when stuck, Nether/End portal auto-follow, combat strafing, torch placement, eating, tool equipping, and bedtime/morning reactions.
- **27-Slot Backpack GUI & Death Recovery**: Open Zain's real Forge inventory right from the Actions tab (`Backpack`). Zain's backpack and equipped armor are safely backed up into Overworld `SavedData` on death and restored when recalled — no lost or duplicated gear.
- **Furnace Smelting & Chest Storage**: Zain automatically smelts raw ores/food in nearby furnaces using coal/charcoal, collects finished ingots/food, and stores surplus bulk items into nearby base chests when his backpack fills up.
- **Gemini Live Voice Brain**: Real-time WebSocket streaming (`16 kHz` PCM mic in → `24 kHz` PCM voice out) that waits for `setupComplete`, auto-reconnects with exponential backoff, pushes silent mid-session world-context updates, animates Zain's head while speaking, supports barge-in interruption, mic device selection, and live volume controls.
- **Roman Urdu, English & Urdu Support**: Defaults to **Roman Urdu** so Minecraft's default bitmap font renders every reply cleanly (switchable between `Roman Urdu`, `English`, and `Urdu (Script)` in the **Key** tab).
- **Full Survival Abilities**: Follow, Stay, Explore, Mine (`ore`, `wood`, `iron`, and `tunnel` 2-high mining with torches), Farm & replant crops, Craft survival essentials, Smelt, Fight hostile mobs, and Return when called.
- **Building Assistant & Video Tutorials**: Load reference images (`.png`/`.jpg`), image folders, or direct tutorial videos (`.mp4`/`.mov`/`.mkv`/`.webm` via optional local `ffmpeg`), analyze designs asynchronously into a block-by-block `BuildPlan`, orient doors/chests/furnaces/ladders/stairs/beds outward, alert missing materials before building, and **require explicit player approval** for large structures or clearing blocks.
- **Persistent Skill & XP Progression**: Mining, Combat, Building, Exploration, Crafting, and Survival improve through real gameplay—saved across world restarts in Overworld `SavedData`.
- **Dedicated-Server Safe**: Client-only packet handlers are isolated in `ClientPacketHandler` behind `DistExecutor` so dedicated Forge servers never crash on client classloading.

## Requirements
- **Java 17** JDK (e.g., Eclipse Temurin 17)
- **Minecraft 1.20.1** with **Forge 47.3.0+**
- Optional (for Gemini AI & Live Voice): a Gemini API key
- Optional (for direct `.mp4`/`.mov`/`.mkv`/`.webm` tutorial analysis): `ffmpeg` on `PATH`

## Secure API Key Setup (In-Game or Local)
**Recommended — In-Game Key Tab**:
1. Press **`Z`** in Minecraft → open the **`Key`** tab.
2. Paste your Gemini API key (masked as `****` on screen) and click **`Save Key`**.
3. Saved ONLY on your PC to `<minecraft-instance>/config/zainai-secrets.properties` — never hardcoded, never sent to chat, logs, or other players.

**Alternative Methods** (checked before local file):
1. Environment variable: `export GEMINI_API_KEY="your_key_here"` (Windows PowerShell: `$env:GEMINI_API_KEY="your_key_here"`)
2. JVM argument: `-DZAIN_GEMINI_API_KEY=your_key_here`

If no API key is configured, Zain clearly reports **No API Key** in the GUI and stays responsive using local offline English & Roman Urdu survival command parsing.

## Build & Run Instructions
1. Extract this project directory and open a terminal inside `zain-ai/`.
2. Run the helper script (requires JDK 17; uses Gradle 8.5):
   - Linux/macOS: `./setup_and_build.sh`
   - Windows: `SETUP_AND_BUILD.bat`
   - Or manually: `gradle wrapper --gradle-version 8.5 && ./gradlew build`
3. The compiled mod JAR appears in `build/libs/zainai-1.20.1-1.0.0.jar`.
4. To launch a dev test client directly: `./gradlew runClient`

## In-Game Controls
- **Spawn Zain**: Use the **Zain Spawn Egg** in Creative or run `/zain summon` in Survival.
- **Open Zain GUI**: Press **`Z`** (rebindable under Controls → Zain AI) or right-click Zain.
- **Voice Push-to-Talk**: Press **`V`** or click the Microphone toggle inside the **Talk** tab.
- **Voice Settings**: Use the **`Key`** tab to set your API key, switch language (`Roman Urdu` / `English` / `Urdu`), pick your microphone input device, and adjust live voice volume.
- **Commands**: `/zain summon`, `/zain recall`, `/zain follow`, `/zain stay`, `/zain explore`, `/zain auto <on|off>`, `/zain status`, `/zain plan approve|cancel`.
