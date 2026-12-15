# Separate clocks (multiplayer)

Implemented in `multiplayer/MpClocks.java`, used by `Actor.process` and `Hero.act`.

## Rules
- Every hero has its own clock. It only moves when that hero acts; an idle player freezes their hero and everything near it.
- Heroes share a clock while an awake monster is within 2 tiles (or the hero's melee reach, if longer) of both (PvP: while they see each other). Invisible heroes never share. On joining, the hero who is behind jumps to the one ahead, together with its buffs and everything on its clock: nothing ticks for the jump.
- Ownership: buffs follow their character; a monster belongs to the nearest hero that reaches it (within 8 tiles, in view, its target, or any distance for allies); a gas cloud to the nearest hero within 8 tiles of it; any other actor to the hero whose turn created it. Everything else runs on the floor clock, which follows the hero furthest ahead.
- Moving an actor between clocks keeps how long it still has to wait.
- On a new floor every hero starts at the same moment (whoever is ahead is moved back with its buffs).

## Order (the same on every phone)
- Host decisions go to `Multiplayer.inbox`, not straight into hero queues.
- The actor thread hands out one decision at a time, only when no clock can move without one, then runs every clock until it needs the next.
- A hero takes a command on every turn. A walk or rest goes on with a CONTINUE that the host decides for each step; any other order replaces it (tap elsewhere mid-walk). Talent and window presses do not interrupt.
- A teammate who keeps a shared fight waiting for 20 s gets a turn passed for them.

## Known limits
- Questions (targets, item lists, yes/no windows) no longer pause the game: their answers come back as UI commands. While an item animation that ends a turn is playing, nothing else acts.
- Gas belongs to one hero's clock; a cloud spanning two heroes far apart follows the nearer one.
