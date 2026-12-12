// Relay for Shattered Pixel Dungeon multiplayer.
// One Durable Object per room code. It holds no game logic: it only passes
// messages between the host phone and the guests.
//
// Connect: wss://<worker>/room/<CODE>?role=host|guest&name=<name>[&rejoin=<id>]
// The host is always player id 0. Guests get ids 1..3.
//
// Messages are JSON text. The relay adds "from" (sender id) to every message it forwards.
//   guest -> relay: forwarded to the host only.
//   host  -> relay: if it has "to": <id>, goes to that player; otherwise to every guest.
// The relay itself sends: welcome, joined, left, closed, error.
// A host message {"t":"start"} locks the room so only players who were already in it can rejoin.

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

  async fetch(request) {
    const url = new URL(request.url);
    const role = url.searchParams.get("role") === "host" ? "host" : "guest";
    const name = cleanName(url.searchParams.get("name"));
    const started = (await this.state.storage.get("started")) === true;
    const known = (await this.state.storage.get("known")) || {}; // id -> name, for rejoin

    let id;
    if (role === "host") {
      if (this.socketFor(0)) return new Response("room code already in use", { status: 409 });
      id = 0;
      await this.state.storage.put("started", false);
      await this.state.storage.put("known", { 0: name });
    } else {
      if (!this.socketFor(0)) return new Response("no such room", { status: 404 });
      const rejoin = parseInt(url.searchParams.get("rejoin"), 10);
      if (!Number.isNaN(rejoin) && rejoin > 0 && rejoin < MAX_PLAYERS && known[rejoin] === name && !this.socketFor(rejoin)) {
        id = rejoin;
      } else if (started) {
        return new Response("game already started", { status: 403 });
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

    server.send(JSON.stringify({ t: "welcome", id, name, started, players: this.players() }));
    if (role === "guest") {
      this.sendTo(0, { t: "joined", id, name, players: this.players() });
      this.broadcastGuests({ t: "joined", id, name, players: this.players() }, id);
    }
    return new Response(null, { status: 101, webSocket: client });
  }

  sendTo(id, obj) {
    const ws = this.socketFor(id);
    if (ws) {
      try { ws.send(typeof obj === "string" ? obj : JSON.stringify(obj)); } catch (e) { /* socket is closing */ }
    }
  }

  broadcastGuests(obj, exceptId) {
    const text = typeof obj === "string" ? obj : JSON.stringify(obj);
    for (const ws of this.state.getWebSockets()) {
      const a = ws.deserializeAttachment();
      if (a && a.id !== 0 && a.id !== exceptId) {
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
    msg.from = a.id; // never trust a client-supplied sender

    if (a.id === 0) {
      if (msg.t === "start") await this.state.storage.put("started", true);
      if (typeof msg.to === "number") {
        this.sendTo(msg.to, msg);
      } else {
        this.broadcastGuests(msg, -1);
      }
    } else {
      this.sendTo(0, msg);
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
    if (a.id === 0) {
      // Host left: the room ends for everyone.
      for (const other of this.state.getWebSockets()) {
        if (other !== ws) {
          try {
            other.send(JSON.stringify({ t: "closed", reason: "host left" }));
            other.close(1000, "host left");
          } catch (e) { /* socket is closing */ }
        }
      }
      await this.state.storage.deleteAll();
    } else {
      const left = { t: "left", id: a.id, name: a.name };
      this.sendTo(0, left);
      this.broadcastGuests(left, a.id);
    }
  }
}
