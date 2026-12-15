import { Miniflare } from "miniflare";
import WebSocket from "ws";
import fs from "node:fs";
import assert from "node:assert/strict";

const script = fs.readFileSync(new URL("../src/index.js", import.meta.url), "utf8");
const mf = new Miniflare({
  modules: true,
  script,
  compatibilityDate: "2025-01-01",
  durableObjects: { ROOMS: { className: "Room", useSQLite: true } },
});
const base = (await mf.ready).toString().replace("http", "ws").replace(/\/$/, "");

function open(path) {
  return new Promise((resolve, reject) => {
    const ws = new WebSocket(base + path);
    const inbox = [];
    const waiters = [];
    ws.on("message", (d) => {
      const m = JSON.parse(d.toString());
      const w = waiters.shift();
      if (w) w(m); else inbox.push(m);
    });
    ws.next = () => new Promise((res, rej) => {
      if (inbox.length) return res(inbox.shift());
      const t = setTimeout(() => rej(new Error("timeout waiting for message")), 3000);
      waiters.push((m) => { clearTimeout(t); res(m); });
    });
    ws.on("open", () => resolve(ws));
    ws.on("unexpected-response", (req, res) => reject(new Error("HTTP " + res.statusCode)));
    ws.on("error", reject);
  });
}
const rejects = async (p, status) => {
  try { await p; } catch (e) { assert.equal(e.message, "HTTP " + status); return; }
  assert.fail("expected HTTP " + status);
};

try {
  // host creates a room
  const host = await open("/room/K7QX?role=host&name=Alice");
  let m = await host.next();
  assert.equal(m.t, "welcome"); assert.equal(m.id, 0);

  // second host with the same code is refused
  await rejects(open("/room/K7QX?role=host&name=Eve"), 409);
  // guest for a missing room is refused
  await rejects(open("/room/ZZZZ?role=guest&name=Bob"), 404);

  // guests join
  const g1 = await open("/room/k7qx?role=guest&name=Bob"); // code is case-insensitive
  m = await g1.next(); assert.equal(m.t, "welcome"); assert.equal(m.id, 1); assert.equal(m.players.length, 2);
  m = await host.next(); assert.equal(m.t, "joined"); assert.equal(m.id, 1); assert.equal(m.name, "Bob");

  const g2 = await open("/room/K7QX?role=guest&name=Cy");
  m = await g2.next(); assert.equal(m.id, 2);
  m = await host.next(); assert.equal(m.id, 2);
  m = await g1.next(); assert.equal(m.t, "joined"); assert.equal(m.id, 2);

  const g3 = await open("/room/K7QX?role=guest&name=Di");
  await g3.next(); await host.next(); await g1.next(); await g2.next();
  // room is full now
  await rejects(open("/room/K7QX?role=guest&name=Extra"), 403);

  // guest -> host only, with a trusted "from"
  g1.send(JSON.stringify({ t: "input", from: 99, cmd: "move" }));
  m = await host.next(); assert.equal(m.t, "input"); assert.equal(m.from, 1);

  // host -> everyone
  host.send(JSON.stringify({ t: "tick", n: 5 }));
  for (const g of [g1, g2, g3]) { m = await g.next(); assert.equal(m.t, "tick"); assert.equal(m.from, 0); }

  // host -> one player
  host.send(JSON.stringify({ t: "snapshot", to: 2, data: "abc" }));
  m = await g2.next(); assert.equal(m.t, "snapshot"); assert.equal(m.data, "abc");

  // a guest leaves and can rejoin its slot after the game starts
  host.send(JSON.stringify({ t: "start" }));
  for (const g of [g1, g2, g3]) await g.next();
  g1.close();
  m = await host.next(); assert.equal(m.t, "left"); assert.equal(m.id, 1);
  await new Promise((r) => setTimeout(r, 100));
  await rejects(open("/room/K7QX?role=guest&name=Stranger"), 403); // started, not a known player
  const g1b = await open("/room/K7QX?role=guest&name=Bob&rejoin=1");
  m = await g1b.next(); assert.equal(m.id, 1); assert.equal(m.started, true);

  // g2 was told that Bob left and then rejoined
  m = await g2.next(); assert.equal(m.t, "left");
  m = await g2.next(); assert.equal(m.t, "joined");

  // a stranger cannot take a seat: all four seats belong to known players
  await rejects(open("/room/K7QX?role=guest&name=Stranger2"), 403);

  // (g3 also heard about Bob leaving and coming back)
  m = await g3.next(); assert.equal(m.t, "left");
  m = await g3.next(); assert.equal(m.t, "joined");
  // the host leaves during the game -> the lowest id still here hosts from now on
  host.close();
  m = await g1b.next(); assert.equal(m.t, "left"); assert.equal(m.id, 0);
  m = await g1b.next(); assert.equal(m.t, "host"); assert.equal(m.id, 1);
  m = await g2.next(); assert.equal(m.t, "left");
  m = await g2.next(); assert.equal(m.t, "host"); assert.equal(m.id, 1);
  m = await g3.next(); assert.equal(m.t, "left");
  m = await g3.next(); assert.equal(m.t, "host");
  await new Promise((r) => setTimeout(r, 100));
  // guests now talk to the new host, and the new host to everyone
  g2.send(JSON.stringify({ t: "cmd" }));
  m = await g1b.next(); assert.equal(m.t, "cmd"); assert.equal(m.from, 2);
  g1b.send(JSON.stringify({ t: "decide" }));
  for (const g of [g2, g3]) { m = await g.next(); assert.equal(m.t, "decide"); assert.equal(m.from, 1); }
  // the old host comes back by name, as a guest
  const back = await open("/room/K7QX?role=guest&name=Alice");
  m = await back.next(); assert.equal(m.t, "welcome"); assert.equal(m.id, 0); assert.equal(m.rejoin, true); assert.equal(m.host, 1);
  m = await g1b.next(); assert.equal(m.t, "joined"); assert.equal(m.id, 0);
  back.close(); g1b.close(); g2.close(); g3.close();
  await new Promise((r) => setTimeout(r, 150));

  // joining a game in progress, while a seat is free
  const h2 = await open("/room/LATE?role=host&name=Hal");
  await h2.next();
  const p1 = await open("/room/LATE?role=guest&name=Pip");
  await p1.next(); await h2.next();
  h2.send(JSON.stringify({ t: "start" }));
  await p1.next();
  await new Promise((r) => setTimeout(r, 100));
  const late = await open("/room/LATE?role=guest&name=Newcomer");
  m = await late.next(); assert.equal(m.t, "welcome"); assert.equal(m.id, 2); assert.equal(m.late, true); assert.equal(m.started, true);
  m = await h2.next(); assert.equal(m.t, "joined"); assert.equal(m.late, true);

  // coming back while the old connection still looks open takes over the seat
  const late2 = await open("/room/LATE?role=guest&name=Newcomer");
  m = await late2.next(); assert.equal(m.t, "welcome"); assert.equal(m.id, 2); assert.equal(m.rejoin, true);
  m = await h2.next(); assert.equal(m.t, "joined"); assert.equal(m.id, 2);
  await new Promise((r) => setTimeout(r, 150));
  // (no "left" for the replaced connection: the next thing the host hears is from the new one)
  late2.send(JSON.stringify({ t: "hello" }));
  m = await h2.next(); assert.equal(m.t, "hello"); assert.equal(m.from, 2);

  // the host removes a player from the lobby: they are told, everyone hears they left, and they cannot come back
  const hk = await open("/room/KICK?role=host&name=Kim");
  await hk.next();
  const kb = await open("/room/KICK?role=guest&name=Bad");
  await kb.next(); await hk.next();
  const kc = await open("/room/KICK?role=guest&name=Cal");
  await kc.next(); await hk.next(); await kb.next();
  hk.send(JSON.stringify({ t: "kick", id: 1 }));
  m = await kb.next(); assert.equal(m.t, "kicked");
  m = await hk.next(); assert.equal(m.t, "left"); assert.equal(m.id, 1);
  m = await kc.next(); assert.equal(m.t, "left"); assert.equal(m.id, 1);
  await new Promise((r) => setTimeout(r, 100));
  await rejects(open("/room/KICK?role=guest&name=Bad"), 403);
  // a guest cannot kick anyone
  kc.send(JSON.stringify({ t: "kick", id: 0 }));
  m = await hk.next(); assert.equal(m.t, "kick"); assert.equal(m.from, 2); // just passed to the host, who ignores it
  // the freed seat takes a new player
  const kd = await open("/room/KICK?role=guest&name=Dee");
  m = await kd.next(); assert.equal(m.id, 1);
  hk.close(); kc.close(); kd.close();
  await new Promise((r) => setTimeout(r, 150));

  // the host's connection drops but it comes back before the room notices: same seat, still hosting
  const hr = await open("/room/BACK?role=host&name=Hope");
  await hr.next();
  const hg = await open("/room/BACK?role=guest&name=Gus");
  await hg.next(); await hr.next();
  hr.send(JSON.stringify({ t: "start" }));
  await hg.next();
  await new Promise((r) => setTimeout(r, 100));
  const hr2 = await open("/room/BACK?role=guest&name=Hope&rejoin=0");
  m = await hr2.next(); assert.equal(m.t, "welcome"); assert.equal(m.id, 0); assert.equal(m.host, 0); assert.equal(m.rejoin, true);
  m = await hg.next(); assert.equal(m.t, "joined"); assert.equal(m.id, 0);
  await new Promise((r) => setTimeout(r, 150));
  hg.send(JSON.stringify({ t: "cmd" }));
  m = await hr2.next(); assert.equal(m.t, "cmd"); assert.equal(m.from, 1); // (no handover happened)
  hr2.close(); hg.close();
  await new Promise((r) => setTimeout(r, 150));

  // the host leaving the lobby still ends the room
  const h3 = await open("/room/LOBY?role=host&name=Ann");
  await h3.next();
  const q1 = await open("/room/LOBY?role=guest&name=Ben");
  await q1.next(); await h3.next();
  h3.close();
  m = await q1.next(); assert.equal(m.t, "closed");
  console.log("relay tests passed");
} finally {
  await mf.dispose();
}
process.exit(0);
