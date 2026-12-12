# Multiplayer alpha: design spec

Target: Android only. 2 to 4 players. Co-op and PvP. Friends play from different places.

## Rooms and connection

- One player creates a room and gets a short code (example `K7QX`). They are the **host**.
- Up to 3 more players join with the code.
- Everyone connects with **WebSockets** to a **Cloudflare Durable Object** (one per room code). It only relays messages and keeps no game logic.
- The host phone runs the authoritative copy of the game. It decides timeouts and sends the resync snapshot.
- The host app runs a foreground service with a wake lock while a room is live, so the game does not freeze when the screen turns off.

## Sync model: deterministic lockstep with host checkpoints

Every phone runs the full game with all heroes in it. Only **inputs** are sent over the network.

1. Each hero's action (move, attack, use item, throw, zap, wait) is a small command.
2. The host stamps commands with an order number and broadcasts them. Every phone applies the same commands in the same order.
3. All gameplay randomness comes from a shared seeded generator. Visual effects use a separate generator so that different screens never change game results.
4. Every few turns each phone sends a short hash of the game state. If a phone disagrees with the host, the host sends a full snapshot (the game already saves and loads through `Bundle`) and that phone reloads from it.

Determinism fixes needed in the base game:
- Actor tie-breaking must use actor id, not hash-set order.
- `Level.mobs` and `Actor.all` become insertion-ordered sets.
- Visual code (sprites, effects, ui, scenes) uses a separate non-gameplay random generator.
- Hero actions run inside the game loop (queued commands), not directly from UI callbacks.

## Turns: elastic rounds

- One shared clock. Heroes are normal actors, so they already take turns in time order.
- A hero that is exploring (nothing hostile aware of it) keeps travelling automatically, so play feels continuous.
- A hero in combat gets a decision timer (default 8 seconds). On timeout the host injects a "rest" command for that hero.
- Players can queue their next action early, so combat feels simultaneous.

## Per player

- Own level, XP, HP, talents, subclass, inventory, quickslots, fog of view.
- A party strip shows teammates' names and HP. Tapping one inspects their gear (read-only).
- Class is chosen per player in the lobby.
- Item identification (which potion is which) is shared by the whole party.

## Co-op rules

- Shared floor, shared level feeling and seed.
- **Shared loot pool:** drops go into a party pool. Anyone can claim an item. Players trade by offer and accept.
- **Death (default):** a dead player spectates and revives at the stairs on the next floor.
- **Difficulty modifiers:** "spectate until the run ends" and "run ends when any player dies".

## PvP modes

All use the same engine; teams can be on or off.

1. **Arena duel:** small fixed map, last hero standing.
2. **Dungeon race:** everyone dives the same floors with damage on between players.
3. **Team vs team:** 2v2 (or 1v2, 1v3) in either the arena or the dungeon race.

Teammates are always visible to each other. Enemies are visible only in line of sight.

## Known risks

- Desyncs are the main risk. The hash check and snapshot resync exist to make them recoverable, but expect some to show up only in real play.
- The host phone is a single point of failure: if the host leaves, the room ends (host migration is out of scope for the alpha).
- Hidden information is not protected from a cheating host or client, since every phone runs the full game. This is acceptable for friends.
