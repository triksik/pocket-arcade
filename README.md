# Pocket Arcade

A tiny mini-games hub for watches — **Wear OS 3.5** (API 30, runs back
to API 26) and **AsteroidOS**, with **multiplayer for up to 6 watches**
across both platforms.

Round and square watches, any size: all layout is in unit space
(100 units across the smaller dimension), so nothing is tuned to one
model. The Wear OS APK is ~49 KB, zero dependencies.

## Download

Prebuilt packages are on the
[Releases page](https://github.com/triksik/pocket-arcade/releases):
`pocket-arcade.apk` for Wear OS, `asteroid-arcade.ipk` for AsteroidOS.
CI rebuilds and republishes both on every push to `main`.

## Games

- **Flappy** — tap to flap. Pipes speed up and the gap shrinks as you score.
- **Snake** — swipe to steer, or turn with the crown (Wear OS). Speeds up as you eat.
- **Breakout** — drag (or crown) to move the paddle, tap to launch. 3 lives, levels speed up.
- **Tap Rush** — 30 seconds, tap the targets, they shrink as you score.

High scores are saved per game.

## Multiplayer (up to 6 watches)

Same Wi-Fi network, no server, no account. One watch hosts a room,
the others join from a discovery list. Everyone races the same game
from the same seed — identical pipes, food, and targets — with a
live leaderboard and ghost birds in Flappy. Wear OS and AsteroidOS
watches can play in the same room. Protocol: [PROTOCOL.md](PROTOCOL.md).

Notes: watches must be on the same subnet with AP/client isolation
off (some guest networks block watch-to-watch traffic). It's a LAN
party protocol — no authentication, by design.

## Wear OS install (sideload)

The APK is debug-signed, so it's for sideloading, not the Play Store.

1. On the watch: Settings → System → About → tap **Build number** 7 times.
2. Settings → Developer options → enable **Wireless debugging**, then
   **Pair new device** — note the IP:port and pairing code.
3. On a computer with adb:
   ```
   adb pair <ip>:<pairing-port> <code>
   adb connect <ip>:<debug-port>     # port shown on the Wireless debugging screen
   adb install pocket-arcade.apk
   ```
   (Or use a phone app like Bugjaeger / Wear Installer with the same pairing flow.)

Build without Gradle: `./build.sh` (aapt2 + javac + d8 + apksigner;
needs JDK 17 + Android SDK platform 30/build-tools, see script header).

## AsteroidOS

QML app in [asteroid/](asteroid/) — AsteroidOS design language
(PageHeader/ListItem/LayerStack) for menus, Canvas games, small C++
UDP backend for multiplayer. Build/install notes and honest
verification status in [asteroid/README.md](asteroid/README.md).
It has not been compiled or run on hardware yet (no Qt/AsteroidOS
SDK on the build VM); the Wear OS build and the shared protocol
logic are tested, the QML is syntax/logic-checked only.
