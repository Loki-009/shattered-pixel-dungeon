# Room clocks (design, not built yet)

Goal: players in different parts of one floor move on their own clocks. Players who are together share a clock.
Everything stays deterministic: every phone must reach the same state without caring which message arrived first.

## 1. Zones
- The floor is split into zones (the generator's rooms; corridors belong to the nearest room).
- A group = the set of players whose zones are connected by "reach": same zone, adjacent zone, or a hunting mob between them.
- Groups are recomputed only at fixed points (after every command is consumed), from game state only.

## 2. One clock and one random stream per group
- Each group has `groupTime`, its own list of actors (heroes + mobs in its zones), and its own random stream.
- Stream seed = hash(party seed, depth, group id, group "epoch"), set up identically on every phone.
- Actors only ever touch their own group's stream, so the order in which two groups are processed does not matter.
  This is what removes the dependence on network timing.

## 3. Scheduling
- The actor loop picks the earliest actor inside a group. Groups are independent: a group waiting for a player's command
  does not stop another group.
- Within a group the existing lockstep rules stay as they are (command queues, idle passes, combat wait).

## 4. Merge and split
- Merge: when two groups come into reach, the slower group's clock jumps forward to the faster one
  (its actors get "catch-up" time, with no random draws). The merged stream = hash(streams of both).
- Split: new groups start at the current time with new streams derived from the old one.
- Both happen at the same fixed point on all phones.

## 5. Things that cross zones
- Gas, fire, water, thrown items, summoned mobs: owned by the group of the cell they are in at that moment.
  If they cross into another group's cells, that group is "touched" and merged (simple and safe).
- Mobs that hunt a player stay in the player's group, wherever they are.

## 6. Checking sync
- Hash per group, keyed by (repair counter, depth, group id, group time bucket).
- A repair snapshot contains all groups, their times and their streams.

## 7. Testing
- Debug line: group ids, times, member heroes.
- Automated two-phone test in CI: two simulated clients walk to different rooms, then meet; hashes must match.

## Open questions
- Boss floors: lock the whole floor into one group (simplest).
- Level feeling, wandering-mob spawns and hunger: spawns tick per group; hunger is per hero already.
