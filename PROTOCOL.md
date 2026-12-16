# Pocket Arcade multiplayer protocol (PA1)

Cross-platform: Wear OS (Java) and AsteroidOS (QML + C++ UDP backend)
speak exactly this. Transport is UDP on the local Wi-Fi network —
no server, no account, no internet. All watches must be on the same
LAN/subnet (AP/client isolation off). Bluetooth is not used: Wear OS
and AsteroidOS have no common Bluetooth game transport, Wi-Fi is the
one radio both sides share.

## Transport

- UDP port **47474**, broadcast to `255.255.255.255` plus unicast where noted.
- Every packet is one UTF-8 text line, fields separated by `|`:

```
PA1|<TYPE>|<room>|<playerId>|<name>|<payload...>
```

- `room`: 4-digit code chosen by the host, shown in the lobby so players
  can tell rooms apart. Discovery ignores room; everything else filters on it.
- `playerId`: 6 lowercase hex chars, random per app launch.
- `name`: short display name, no `|` characters, max 12 chars.
  Wear OS sends e.g. `TicWatch`, AsteroidOS sends e.g. `Asteroid`.
  A `#<slot>` suffix is added by UIs when names collide.
- Max **6 players** per room including the host. A 7th join gets `FULL`.

## Roles

One watch is the **host**: it owns the roster, the game choice, the
start countdown, and the final results. Everyone (host included)
simulates their own game locally from a shared seed, so there is no
input-latency problem and a dropped packet never desyncs a game —
only the live leaderboard/ghosts use the network.

## Messages

| Type | From | Payload | Meaning |
|---|---|---|---|
| `ANNOUNCE` | host, broadcast 1/s in lobby | `game\|count\|state` | Room discovery. `state` = `lobby` or `playing`. |
| `JOIN` | client → host unicast | *(empty)* | Ask to join. Retried 1/s until WELCOME/FULL. |
| `WELCOME` | host → client unicast | `slot\|game` | You're in. `slot` 0–5 (0 = host), decides your colour. |
| `FULL` | host → client unicast | *(empty)* | Room already has 6 players. |
| `ROSTER` | host, broadcast on change + 1/s in lobby | `game;slot:playerId:name;slot:playerId:name;…` | Authoritative player list. |
| `START` | host, broadcast ×3 | `game\|seed\|delayMs` | Race starts in `delayMs` (3000). Seed feeds the shared RNG. |
| `STATE` | everyone, broadcast 8/s while racing | `score\|alive\|aux` | Live progress. Host relays copies it receives with a trailing `|r` field so it never relays twice. |
| `FINISH` | everyone, broadcast ×3 | `score` | I'm done (dead / time up / cleared). |
| `RESULT` | host, broadcast ×3 | `slot:score;slot:score;…` | Final ranking, best first. |
| `LEAVE` | anyone, broadcast | *(empty)* | Leaving the room. |
| `PING` | client → host unicast 1/s in lobby | *(empty)* | Keeps roster entry alive. Host drops entries silent > 5 s in lobby. |

`game` is one of `flappy`, `snake`, `breakout`, `tap`, `2048`,
`simon`, `whack`, `catch` (the 8 race games; Pong, Mines, Blocks
and Asteroids are single-player).

`STATE.aux` per game: flappy = bird Y × 10 (for ghost birds),
snake = length, breakout = lives × 100 + bricks left, tap = 0.

## Race flow

1. Host picks a game, opens a room, broadcasts `ANNOUNCE`.
2. Joiners see rooms in a discovery list, tap one, send `JOIN`.
3. Host assigns slots, broadcasts `ROSTER`. Lobby shows all players.
4. Host taps Start → `START` with a random seed and 3 s countdown.
   Everyone runs the same game from the same seed:
   - Flappy: identical pipe-gap sequence; other players shown as
     translucent ghost birds.
   - Snake: identical food sequence on your own board.
   - Breakout: identical brick layout; score race.
   - Tap Rush: identical target sequence, 30 s.
   - 2048: identical tile spawns, 90 s. Simon: identical sequence.
     Whack-a-Mole: identical mole order, 30 s. Star Catch:
     identical drops, 45 s. (Consumption order in GAMES.md.)
5. `STATE` at 8 Hz drives the live leaderboard (and flappy ghosts).
6. When a player finishes they send `FINISH`. When everyone has
   finished — or the host ends the race early from the waiting
   screen — the host broadcasts `RESULT` and everyone shows the podium.
7. Anyone can `LEAVE` back to the menu at any time. If the host
   leaves mid-race, clients keep racing locally and show their own
   result; the room is gone.

## Shared RNG (must match on both platforms)

32-bit LCG, same constants everywhere:

```
state = seed (nonzero)
next(): state = state * 1664525 + 1013904223   (uint32 overflow)
nextFloat(): (next() >> 8) / 16777216.0        // [0, 1)
```

Sequences are pre-generated at race start (e.g. 256 flappy gaps,
256 tap targets, 256 snake foods) so consumption order can't drift.

## Trust model

LAN party protocol: no authentication, no encryption. Anyone on the
network can see scores and join an open room. That's the point —
it's for playing with people in the same room.
