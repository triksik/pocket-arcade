# Pocket Arcade game collection

12 games, same rules on Wear OS and AsteroidOS. Unit space everywhere
(100 units across the smaller screen dimension, origin centre).
Menu is a scrollable list (drag + crown on Wear OS), Multiplayer first.

| # | Game | Controls | Score | Multiplayer race |
|---|------|----------|-------|------------------|
| 1 | Flappy | tap | pipes | yes, ghost birds |
| 2 | Snake | swipe / crown | food eaten | yes, same food seed |
| 3 | Breakout | drag / crown, tap launch | brick points | yes |
| 4 | Tap Rush | tap targets, 30 s | hits | yes, same targets |
| 5 | 2048 | swipe | merge points | yes, 90 s, same tile spawns |
| 6 | Simon | tap 4 pads, repeat sequence | rounds completed | yes, same sequence |
| 7 | Whack-a-Mole | tap moles, 30 s | moles whacked | yes, same mole order |
| 8 | Pong | drag paddle vs AI, first to 5 | goals scored | single-player |
| 9 | Star Catch | drag basket, 45 s | stars caught (bombs -3) | yes, same drops |
| 10 | Mines | tap reveal, flag-mode toggle | safe cells revealed | single-player |
| 11 | Blocks | swipe move, tap rotate, swipe down drop | lines x 100 + drops | single-player |
| 12 | Asteroids | drag ship, auto-fire, survive | rocks destroyed | single-player |

## New game rules (both platforms identical)

- **2048**: 4x4 grid, swipe slides/merges, new tile 2 (90%) or 4 (10%)
  in a random empty cell after each effective move. Game over when no
  moves remain. Race mode: 90 s timer, then finish with current score.
- **Simon**: 4 coloured pads (2x2). Sequence grows by one each round;
  pads flash with a tone-less visual pulse (watches may be muted).
  Wrong pad = game over. Score = rounds completed.
- **Whack-a-Mole**: 3x3 holes, one mole at a time, visible window
  shrinks from 900 ms to 450 ms. 30 s. Misses just waste time.
- **Pong**: player paddle bottom (drag/crown), AI paddle top tracking
  with capped speed + error. Ball speeds up each hit. First to 5.
  Score = player goals. Win or lose, game ends at 5.
- **Star Catch**: basket at bottom follows drag. Stars fall (+1),
  bombs fall (-3 and brief stun flash). Spawn interval shrinks.
  45 s.
- **Mines**: 7x7 grid, 8 mines, first tap always safe (mines placed
  after first reveal, excluding it and neighbours). Numbers show
  adjacent mines, flood-fill on zero. Flag mode toggle button;
  flagged cells can't be revealed. Win = all safe cells revealed.
  Score = safe cells revealed (+50 win bonus).
- **Blocks**: 10x16 well, 7 tetrominoes, swipe left/right moves,
  tap rotates, swipe down hard-drops. Gravity interval shrinks per
  level (every 5 lines). Line clear = 100/300/500/800.
- **Asteroids**: ship follows drag (relative), auto-fires upward
  every 280 ms. Rocks drift down/sideways, split once into two
  smaller. 3 lives, brief invulnerability after a hit. Score = rocks
  destroyed (big 10, small 20).

## Multiplayer seeding for new race games

Same LCG as PROTOCOL.md. Each game consumes the seeded float sequence
from the start, in this order, identically on both platforms:

- 2048: per spawn, float for cell index (among empty cells, row-major),
  float for value (<0.9 = 2 else 4). Initial two spawns included.
- Simon: per sequence step, float -> pad = floor(f*4).
- Whack: per mole, float -> hole = floor(f*9).
- Catch: per drop, float for x (-36..36), float for kind (<0.22 bomb).

Single-player uses the same code with a random seed.

## Six more games (18 total)

- **Reaction** (race): 5 rounds, wait for green then tap. False start
  = 1000 ms round, no tap in 2000 ms = 2000 ms round.
  Score = max(0, 5000 - totalMs).
- **Number Rush** (race): tap 1..16 in order on a shuffled 4x4 grid,
  90 s cap. Score = tapped*100 + finish time bonus.
- **Memory Pairs** (race): 4x3 cards, 6 shape pairs, mismatch flips
  back after 700 ms, 120 s cap.
  Score = pairs*200 - flips*5 + finish time bonus.
- **Fruit Slice** (race): swipe through launched fruit (+10), avoid
  bombs (-30 and 1 s stun), 45 s.
- **Stack** (single): tap to drop sliding blocks, overhang is cut,
  perfect alignment within 1.5 units keeps width + bonus.
  Score = floors*10 + perfects*25.
- **Lane Dodge** (single): 3-lane traffic dodger, swipe/tap to
  change lane, near-miss +5, crash ends the run.

Seeding for the new race games (same LCG, consumption order normative):
Reaction 1 float/round (delay 1200+f*2800 ms); Number Rush 15 floats
(Fisher-Yates i=15..1); Memory Pairs 11 floats (i=11..1); Fruit Slice
4 floats/spawn every 700 ms (x, vx, vy, kind; kind<0.18 bomb).
