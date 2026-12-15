// Relay for Shattered Pixel Dungeon multiplayer.
// One Durable Object per room code. It holds no game logic: it only passes
// messages between the host and the guests.
//
// Connect: wss://<worker>/room/<CODE>?role=host|guest&name=<name>[&rejoin=<id>]
// The player who opens the room is id 0 and the first host. Guests get ids 1..3.
//
// Messages are JSON text. The relay adds "from" (sender id) to every message it forwards.
//   guest -> relay: forwarded to the current host only.
//   host  -> relay: if it has "to": <id>, goes to that player; otherwise to everyone else.
// The relay itself sends: welcome, joined, left, host, closed, error.
// A host message {"t":"start"} starts the game. After that:
//   - a player who left can come back with the same name (they get their old id back);
//   - a new player can still join while there is a free seat (the host decides what happens);
//   - if the host leaves, the connected player with the lowest id becomes the host ("host" message).
// Before the start, the host leaving still ends the room.

const MAX_PLAYERS = 4;
const MAX_MESSAGE_BYTES = 900 * 1024; // Workers allow 1 MiB per frame

export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    const m = url.pathname.match(/^\/room\/([A-Za-z0-9]{3,8})$/);
    if (!m) {
      return new Response("spd-relay ok", { status: 200 });
    }
    if (request.headers.get("Upgrade") !== "websocket") {
      return new Response("expected a websocket", { status: 426 });
    }
    const code = m[1].toUpperCase();
    const stub = env.ROOMS.get(env.ROOMS.idFromName(code));
    return stub.fetch(request);
  },
};

function cleanName(raw) {
  const s = (raw || "player").replace(/[^\p{L}\p{N} _-]/gu, "").trim().slice(0, 16);
  return s.length ? s : "player";
}

export class Room {
  constructor(state, env) {
    this.state = state;
    this.env = env;
  }

  // which Cloudflare data centre this room runs in (for the players' network diagnostics)
  learnColo() {
    this.colo = "";
    fetch("https://www.cloudflare.com/cdn-cgi/trace")
      .then((r) => r.text())
      .then((t) => {
        const m = t.match(/^colo=(\w+)$/m);
        if (m) this.colo = m[1];
      })
      .catch(() => {});
  }

  players() {
    const out = [];
    for (const ws of this.state.getWebSockets()) {
      const a = ws.deserializeAttachment();
      if (a) out.push({ id: a.id, name: a.name });
    }
    out.sort((x, y) => x.id - y.id);
    return out;
  }

  socketFor(id) {
    for (const ws of this.state.getWebSockets()) {
      const a = ws.deserializeAttachment();
      if (a && a.id === id) return ws;
    }
    return null;
  }

  async hostId() {
    const h = await this.state.storage.get("hostId");
    return typeof h === "number" ? h : 0;
  }

  async fetch(request) {
    const url = new URL(request.url);
    const role = url.searchParams.get("role") === "host" ? "host" : "guest";
    const name = cleanName(url.searchParams.get("name"));

    let id;
    let rejoined = false;
    let late = false;
    let started;
    let hostId;
    if (role === "host") {
      if (this.state.getWebSockets().length > 0) return new Response("room code already in use", { status: 409 });
      id = 0;
      started = false;
      hostId = 0;
      await this.state.storage.deleteAll();
      await this.state.storage.put({ started: false, known: { 0: name }, hostId: 0 });
    } else {
      const banned = (await this.state.storage.get("banned")) || [];
      if (banned.includes(name)) return new Response("the host removed you from this room", { status: 403 });
      started = (await this.state.storage.get("started")) === true;
      hostId = await this.hostId();
      const known = (await this.state.storage.get("known")) || {}; // id -> name
      const rejoinParam = parseInt(url.searchParams.get("rejoin"), 10);
      const hostBack = started && rejoinParam === hostId && known[hostId] === name;
      if (!this.socketFor(hostId) && !hostBack) return new Response("no such room", { status: 404 });
      const rejoin = parseInt(url.searchParams.get("rejoin"), 10);
      if (started && rejoin === hostId && known[hostId] === name) {
        // the host lost its connection and is back before the room noticed: it takes its seat back and keeps hosting
        const old = this.socketFor(hostId);
        if (old) {
          old.serializeAttachment(null); // (its close is not a "left": the host is back)
          try { old.close(1000, "replaced by a new connection"); } catch (e) { /* already closing */ }
        }
        id = hostId;
        rejoined = true;
      } else if (!Number.isNaN(rejoin) && rejoin >= 0 && rejoin < MAX_PLAYERS && known[rejoin] === name && !this.socketFor(rejoin)) {
        id = rejoin;
        rejoined = true;
      } else if (started) {
        // the same name comes back to its old seat, even if its old connection has not timed out yet
        // (never the seat of the host that is hosting right now)
        for (let i = 0; i < MAX_PLAYERS; i++) {
          if (known[i] === name && i !== hostId) {
            const old = this.socketFor(i);
            if (old) {
              old.serializeAttachment(null); // its close is not a "left": the player is back
              try { old.close(1000, "replaced by a new connection"); } catch (e) { /* already closing */ }
            }
            id = i; rejoined = true; break;
          }
        }
        // otherwise a free seat, if there is one
        if (id === undefined) {
          for (let i = 1; i < MAX_PLAYERS; i++) {
            if (known[i] === undefined && !this.socketFor(i)) { id = i; late = true; break; }
          }
        }
        if (id === undefined) return new Response("room is full", { status: 403 });
        if (late) {
          known[id] = name;
          await this.state.storage.put("known", known);
        }
      } else {
        for (let i = 1; i < MAX_PLAYERS; i++) {
          if (!this.socketFor(i)) { id = i; break; }
        }
        if (id === undefined) return new Response("room is full", { status: 403 });
        known[id] = name;
        await this.state.storage.put("known", known);
      }
    }

    const pair = new WebSocketPair();
    const [client, server] = Object.values(pair);
    this.state.acceptWebSocket(server);
    server.serializeAttachment({ id, name });

    server.send(JSON.stringify({ t: "welcome", id, name, started, host: hostId, rejoin: rejoined, late, players: this.players() }));
    if (role === "guest") {
      this.broadcast({ t: "joined", id, name, rejoin: rejoined, late, players: this.players() }, id);
    }
    return new Response(null, { status: 101, webSocket: client });
  }

  sendTo(id, obj) {
    const ws = this.socketFor(id);
    if (ws) {
      try { ws.send(typeof obj === "string" ? obj : JSON.stringify(obj)); } catch (e) { /* socket is closing */ }
    }
  }

  // to everyone connected except one id
  broadcast(obj, exceptId) {
    const text = typeof obj === "string" ? obj : JSON.stringify(obj);
    for (const ws of this.state.getWebSockets()) {
      const a = ws.deserializeAttachment();
      if (a && a.id !== exceptId) {
        try { ws.send(text); } catch (e) { /* socket is closing */ }
      }
    }
  }

  async webSocketMessage(ws, message) {
    const a = ws.deserializeAttachment();
    if (!a) return;
    if (typeof message !== "string") return; // text only
    if (message.length > MAX_MESSAGE_BYTES) {
      ws.send(JSON.stringify({ t: "error", reason: "message too large" }));
      return;
    }
    let msg;
    try { msg = JSON.parse(message); } catch (e) { return; }
    if (!msg || typeof msg !== "object" || typeof msg.t !== "string") return;
    if (msg.t === "rping") {
      // answered by the room server itself: measures the trip to the server alone, and says where it runs
      try { ws.send(JSON.stringify({ t: "rpong", ts: msg.ts, colo: this.colo || "" })); } catch (e) { /* closing */ }
      if (this.colo === undefined) this.learnColo();
      return;
    }
    msg.from = a.id; // never trust a client-supplied sender

    const hostId = await this.hostId();
    if (a.id === hostId && msg.t === "kick") {
      await this.kick(msg.id, hostId);
      return;
    }
    if (a.id === hostId) {
      if (msg.t === "start") await this.state.storage.put("started", true);
      if (typeof msg.to === "number") {
        this.sendTo(msg.to, msg);
      } else {
        this.broadcast(msg, a.id);
      }
    } else {
      this.sendTo(hostId, msg);
    }
  }

  // the host removes a player: they are told, disconnected, and cannot come back to this room under that name
  async kick(id, hostId) {
    if (typeof id !== "number" || id === hostId || id < 0 || id >= MAX_PLAYERS) return;
    const known = (await this.state.storage.get("known")) || {};
    const target = this.socketFor(id);
    const name = target ? target.deserializeAttachment().name : known[id];
    if (name) {
      const banned = (await this.state.storage.get("banned")) || [];
      if (!banned.includes(name)) banned.push(name);
      await this.state.storage.put("banned", banned);
    }
    const started = (await this.state.storage.get("started")) === true;
    if (!started && known[id] !== undefined) {
      // in the lobby the seat is free again (during a game it stays with the hero that left)
      delete known[id];
      await this.state.storage.put("known", known);
    }
    if (target) {
      try { target.send(JSON.stringify({ t: "kicked" })); } catch (e) { /* closing */ }
      await this.handleLeave(target);
      try { target.close(1000, "removed by the host"); } catch (e) { /* closing */ }
    }
  }

  async webSocketClose(ws, code, reason, wasClean) {
    await this.handleLeave(ws);
    try { ws.close(code, reason); } catch (e) { /* already closed */ }
  }

  async webSocketError(ws) {
    await this.handleLeave(ws);
  }

  async handleLeave(ws) {
    const a = ws.deserializeAttachment();
    if (!a) return;
    ws.serializeAttachment(null); // (close and error can both arrive: only handle it once)
    const others = [];
    for (const o of this.state.getWebSockets()) {
      if (o === ws) continue;
      const oa = o.deserializeAttachment();
      if (oa) others.push({ ws: o, id: oa.id, name: oa.name });
    }
    if (others.length === 0) {
      await this.state.storage.deleteAll();
      return;
    }
    const hostId = await this.hostId();
    const started = (await this.state.storage.get("started")) === true;
    if (a.id === hostId && !started) {
      // the host left the lobby: the room ends for everyone
      for (const o of others) {
        try {
          o.ws.send(JSON.stringify({ t: "closed", reason: "host left" }));
          o.ws.close(1000, "host left");
        } catch (e) { /* socket is closing */ }
      }
      await this.state.storage.deleteAll();
      return;
    }
    this.broadcast({ t: "left", id: a.id, name: a.name }, a.id);
    if (a.id === hostId) {
      // the game goes on: the connected player with the lowest id hosts from now on
      others.sort((x, y) => x.id - y.id);
      const next = others[0];
      await this.state.storage.put("hostId", next.id);
      this.broadcast({ t: "host", id: next.id, name: next.name, prev: a.id }, a.id);
    }
  }
}
