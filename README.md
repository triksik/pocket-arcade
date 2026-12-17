# Pocket Arcade

A tiny mini-games hub for watches — **Wear OS 3.5** (API 30, runs back
to API 26) and **AsteroidOS**, with **multiplayer for up to 6 watches**
across both platforms.

Round and square watches, any size: all layout is in unit space
(100 units across the smaller dimension), so nothing is tuned to one
model. The Wear OS APK is ~69 KB, zero dependencies.

## Download

Prebuilt packages are on the
[Releases page](https://github.com/triksik/pocket-arcade/releases):
`pocket-arcade.apk` for Wear OS, `asteroid-arcade.ipk` for AsteroidOS.
CI rebuilds and republishes both on every push to `main`.

## Games (18)

Flappy · Snake · Breakout · Tap Rush · 2048 · Simon · Whack-a-Mole ·
Pong · Star Catch · Mines · Blocks · Asteroids · Reaction ·
Number Rush · Memory Pairs · Fruit Slice · Stack · Lane Dodge

12 of them are multiplayer races; Pong, Mines, Blocks, Asteroids,
Stack and Lane Dodge are single-player.

Scrollable menu, high scores saved per game, crown support on Wear OS
(menu, snake steering, paddles). Full rules in [GAMES.md](GAMES.md).

## Multiplayer (up to 6 watches)

Local Bluetooth, no Wi-Fi, no server, no account. One watch hosts
a room, the others join from a nearby-hosts list — watches just
need to be within Bluetooth range. No pairing needed. Everyone
races the same game from the same seed — identical pipes, food,
and targets — with a live leaderboard and ghost birds in Flappy.
Wear OS and AsteroidOS watches can play in the same room.
Protocol: [PROTOCOL.md](PROTOCOL.md).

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
Bluetooth backend for multiplayer. Build/install notes and honest
verification status in [asteroid/README.md](asteroid/README.md).
It cross-compiles with the official AsteroidOS SDK (see
tools/fetch-asteroid-deps.sh) but has not run on AsteroidOS
hardware yet.
