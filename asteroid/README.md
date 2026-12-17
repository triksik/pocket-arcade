# Pocket Arcade for AsteroidOS (`asteroid-arcade`)

An 18-game mini-games collection for AsteroidOS — Flappy, Snake,
Breakout, Tap Rush, 2048, Simon, Whack-a-Mole, Pong, Star Catch,
Mines, Blocks, Asteroids, Reaction, Number Rush, Memory Pairs,
Fruit Slice, Stack and Lane Dodge (rules in `../GAMES.md` and
`../NEW_GAMES_SPEC.md`) — with local
Bluetooth multiplayer for up to 6 nearby watches, AsteroidOS and
Wear OS mixed.
Menu is a scrollable list: Multiplayer first, then the 18 games.
This is the AsteroidOS port of the Wear OS app in `../app/`;
both speak the PA1 protocol in `../PROTOCOL.md` (Bluetooth
Classic RFCOMM, service UUID
`9f3a2c10-7b4e-4d5a-9c1e-706163617263`, no Wi-Fi, no server,
no account, no pairing).

Same rules and unit-space geometry as the Java version
(100 units across the smaller screen dimension, origin centre),
so it scales to round and square watches of any size with no
model-specific code. Menu/lobby screens use the asteroid-launcher
design language (FlatMesh, PageHeader, ListItem, LayerStack);
games are fullscreen Canvas. High scores persist via
Qt.labs.settings.

## Multiplayer

- **Host game** → pick a game → your watch becomes discoverable
  over Bluetooth and you get a 4-digit room code and a lobby.
  Share the code so players can tell rooms apart.
- **Join game** → nearby Bluetooth hosts appear in a list → tap
  one to connect and join its lobby → wait for the host to Start.
- 12 of the games are races: Flappy, Snake, Breakout, Tap Rush,
  2048 (90 s), Simon, Whack-a-Mole (30 s), Star Catch (45 s),
  Reaction (5 rounds), Number Rush, Memory Pairs and
  Fruit Slice (45 s). Pong, Mines, Blocks, Asteroids, Stack and
  Lane Dodge are single-player.
- Everyone simulates their own game from a shared seed (identical
  pipe gaps / food / targets / tile spawns / Simon sequence / mole
  order / star drops), `STATE` at 8 Hz drives the live
  leaderboard and translucent ghost birds in Flappy, host
  broadcasts the final `RESULT` podium.
- Local only: watches must be within Bluetooth range (~10 m).
  No Wi-Fi or internet is involved. The host accepts up to 5
  client connections; a 7th player is told the room is full.

## Layout

```
CMakeLists.txt                  ECM + AsteroidApp6, mirrors other AsteroidOS apps
asteroid-arcade.desktop.template launcher entry (icon: ios-game-controller-b-outline)
runscript.in                    invoker launcher script
src/CMakeLists.txt              asteroid_app_qml_module, links Qt6::Bluetooth + Qt6::Qml
src/main.cpp                    registers BtNet, AsteroidApp::main
src/btnet.{h,cpp}               RFCOMM server/client/discovery exposed to QML
src/main.qml                    the whole app: UI, games, PA1 protocol logic
```

All icon names (menu + desktop) are verified against the local
asteroid-icons-ion checkout.

## Build / install

Build inside an AsteroidOS build environment (meta-asteroid layer
or the AsteroidOS SDK), where ECM, AsteroidApp6 and Qt6 are
available:

```
cmake -B build -DCMAKE_INSTALL_PREFIX=/usr
cmake --build build
# package as .ipk via CPack (configured in CMakeLists.txt), or
cmake --install build --prefix /path/to/rootfs
```

On the watch, install the `.ipk` with `opkg install`, or copy
manually: `libasteroid-arcade.so` to `/usr/lib/`, the generated
`asteroid-arcade` runscript to `/usr/bin/`, and the generated
`.desktop` file to `/usr/share/applications/`. Then launch
"Arcade" from the app grid. Bluetooth must be on for
multiplayer; single-player works offline.

## Verification status — read before trusting

**Not yet run on hardware, and not compiled**: there is no Qt
runtime or AsteroidOS SDK on the build VM, so this port has
never been built, launched, or played. What *was* checked
statically (2026-12-16):

- Structure, CMake and desktop template mirror the working
  browser shell in `~/workspace/asteroid-browser/shell/`.
- Only qml-asteroid properties already used by that shell appear
  in `main.qml`; icon names verified against local files.
- Brace/paren balance and a JS syntax pass over the game and
  protocol logic; LCG sequence cross-checked against an
  independent uint32 implementation.
- Round-bezel geometry for UI elements checked numerically
  (see the header comment in `src/main.qml`).

Unverified and likely to need a fix-up pass on first build/run:

- CMake/AUTOMOC and `asteroid_app_qml_module` behaviour with the
  extra C++ source and Qt6::Network link.
- `qmlRegisterType` timing relative to `AsteroidApp::main`
  creating its QML engine.
- LayerStack push/pop semantics (especially swipe-right pop
  detection and popping several layers back to the menu).
- Canvas rendering details (text metrics, arc direction,
  frame pacing) and touch handling vs. LayerStack swipe gestures.
- Actual BlueZ RFCOMM behaviour on hardware: insecure server
  listen, discoverability while hosting, SDP service-UUID
  filtering in discovery results (named devices with an empty
  UUID list are listed as a fallback), and multi-client
  accept/relay — none of it testable on the build VM.
- Interop with the Wear OS build end-to-end (roster slot/name
  matching, seed sequences, ghost/leaderboard sync).

Known deliberate deviations/choices:

- Host relays STATE/FINISH once with a trailing `|r` field
  (PROTOCOL.md), so every client sees everyone else, without
  relay loops. Routing is inside BtNet: host writes to all
  client sockets, a client writes to the host socket.
- Breakout level-clear / life-loss relaunches the ball
  immediately in multiplayer (single-player waits for a tap,
  like the Java version), so a race never stalls on one player.
- No rematch flow: after the podium, everyone leaves to the menu
  and the host opens a new room.
