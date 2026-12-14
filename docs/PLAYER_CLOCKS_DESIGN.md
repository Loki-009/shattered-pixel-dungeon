# Player clocks (design, not built yet)

Replaces the room-group idea in ROOM_CLOCKS_DESIGN.md. Same machinery, simpler to reason about.

## Idea
- Every player has their own clock (`playerTime`) and their own random stream.
- The floor has a master clock. Floor-wide things (new monster spawns, gas, fire, level timers) run on it.
- Players who meet share one clock. Players who part get their own clocks again.

## Meeting
- Two players "meet" when they can see each other or are within reach (a fixed rule on game state only, never on network timing).
- Meeting is checked at fixed points: after every consumed command.
- On meeting, the slower clock jumps forward to the faster (no random draws, only catch-up time). Streams merge:
  stream = hash(stream A, stream B).
- On parting, each player keeps the merged clock value and gets a new stream derived from the merged one.

## Who owns a monster
- Each monster runs on the clock of the nearest player that can reach it.
- Ties are broken by lowest player number, so every phone decides the same way.
- A monster chasing a player stays on that player's clock, wherever it goes.
- A monster nobody can reach is frozen (it keeps its time) until a player comes near.

## Random numbers
- An actor only ever draws from the stream of its owner's clock.
- Order between different players' clocks does not matter, so network timing cannot change results.

## Master clock
- master = the fastest player clock; floor-wide things advance up to it.
- Hunger, buffs and regeneration stay on the owner's own clock.

## Checking sync
- One hash per player clock, keyed by (repair counter, depth, player, time bucket).
- A repair snapshot contains all clocks and streams.

## Testing
- Debug line with each player's clock, which players are merged and who owns which monster.
- Automated two-phone test in CI: two clients walk apart, fight on their own, then meet. Hashes must match.

## Open questions
- Boss floors: lock everybody onto one clock.
- Thrown items, summons and effects that cross between clocks: owned by the clock of whoever caused them.
- Shared loot (class items, keys): picked up on the picker's clock, visible to all.
