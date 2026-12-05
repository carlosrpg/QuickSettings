// QuickSettings relay: lets a paired phone reach the car when they are not on the same Wi-Fi.
// The car keeps one outbound WebSocket to its Durable Object; a phone's https request to
// /c/<carId>/... is forwarded over it and the car answers it like a LAN request. The car checks
// the phone's token; the relay only forwards. Design: docs/companion-api.md.
// Each car proves itself with a secret of its own: the first one a car id connects with is kept
// (as its SHA-256) and from then on only that secret may take the id. No shared key, so the
// relay's address can ship in public builds.
import { DurableObject } from "cloudflare:workers";

const CAR_ID = /^[A-Za-z0-9_-]{8,64}$/;
const CAR_SECRET = /^[A-Za-z0-9_-]{32,128}$/;
const ANSWER_MS = 15_000;
// Pairing waits for someone in the car to tap Allow (the car gives up after 60 s).
const PAIR_ANSWER_MS = 70_000;
// The car pings every 30 s; after this long without one it counts as offline.
const ONLINE_MS = 75_000;
const MAX_BODY = 64 * 1024;

export default {
  async fetch(req, env) {
    const url = new URL(req.url);
    if (url.pathname === "/car") {
      // The car's own connection; its Durable Object checks the car's secret.
      const id = url.searchParams.get("id") || "";
      if (!CAR_ID.test(id) || !CAR_SECRET.test(req.headers.get("x-car-secret") || "")) {
        return new Response("forbidden", { status: 403 });
      }
      if (req.headers.get("upgrade") !== "websocket") return new Response("expected websocket", { status: 426 });
      return stub(env, id).fetch(req);
    }
    const m = url.pathname.match(/^\/c\/([^/]+)(\/.*)?$/);
    if (!m || !CAR_ID.test(m[1])) return new Response("not found", { status: 404 });
    if (!m[2]) return Response.redirect(`${url.origin}/c/${m[1]}/`, 301); // the page uses relative paths
    return stub(env, m[1]).fetch(req);
  },
};

function stub(env, id) {
  return env.CARS.get(env.CARS.idFromName(id));
}

/** SHA-256 of a string, as hex. */
async function sha256(s) {
  const d = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(s));
  return [...new Uint8Array(d)].map(b => b.toString(16).padStart(2, "0")).join("");
}

/** Constant-time comparison of two equal-length hex digests. */
function sameDigest(a, b) {
  const enc = new TextEncoder();
  return a.length === b.length && crypto.subtle.timingSafeEqual(enc.encode(a), enc.encode(b));
}

const opened = ws => (ws.deserializeAttachment() || {}).connectedAt || 0;

const json = (status, body) => new Response(JSON.stringify(body), {
  status, headers: { "content-type": "application/json; charset=utf-8", "cache-control": "no-store" },
});

export class Car extends DurableObject {
  constructor(ctx, env) {
    super(ctx, env);
    this.pending = new Map();
    this.next = 1;
    // Answered without waking the object, so an idle car costs nothing.
    ctx.setWebSocketAutoResponse(new WebSocketRequestResponsePair("ping", "pong"));
  }

  async fetch(req) {
    const url = new URL(req.url);
    if (url.pathname === "/car") {
      // First connection for this id: its secret becomes the id's. Later ones must match it.
      const digest = await sha256(req.headers.get("x-car-secret") || "");
      const owner = await this.ctx.storage.get("secret");
      if (!owner) await this.ctx.storage.put("secret", digest);
      else if (!sameDigest(owner, digest)) return new Response("forbidden", { status: 403 });
      for (const old of this.ctx.getWebSockets()) {
        try { old.close(1012, "replaced"); } catch (e) { /* already closing: replaced before */ }
      }
      const [client, server] = Object.values(new WebSocketPair());
      this.ctx.acceptWebSocket(server);
      server.serializeAttachment({ connectedAt: Date.now(), carId: url.searchParams.get("id") });
      return new Response(null, { status: 101, webSocket: client });
    }

    const carId = url.pathname.split("/")[2];
    const path = url.pathname.slice(`/c/${carId}`.length);
    const ws = this.car();
    const lastSeenMs = ws ? this.seen(ws) : (await this.ctx.storage.get("lastSeen")) || 0;
    if (path === "/api/ping") return json(200, { carId, online: !!ws, lastSeenMs, path: "relay" });
    if (!ws) return json(503, { ok: false, blocked: "CAR_OFFLINE", lastSeenMs });

    const body = req.method === "POST" ? await req.text() : "";
    if (body.length > MAX_BODY) return json(413, { error: "TOO_LARGE" });
    const id = this.next++;
    const answer = new Promise(resolve => {
      const timer = setTimeout(() => { this.pending.delete(id); resolve(null); }, path === "/api/pair" ? PAIR_ANSWER_MS : ANSWER_MS);
      this.pending.set(id, r => { clearTimeout(timer); resolve(r); });
    });
    try {
      ws.send(JSON.stringify({
        id, method: req.method, path, query: url.search.slice(1),
        authorization: req.headers.get("authorization") || "", body,
      }));
    } catch (e) {
      this.pending.delete(id);
      return json(503, { ok: false, blocked: "CAR_OFFLINE", lastSeenMs });
    }
    const r = await answer;
    if (!r) return json(504, { ok: false, blocked: "CAR_OFFLINE", lastSeenMs });
    const bytes = Uint8Array.from(atob(r.body || ""), c => c.charCodeAt(0));
    const headers = { "content-type": r.type || "application/octet-stream", "cache-control": r.cache || "no-store" };
    return new Response(r.status === 204 ? null : bytes, { status: r.status || 502, headers });
  }

  /**
   * The car's socket, if it is connected and pinged recently. The newest one: a socket it replaced can stay listed
   * until its close completes, which takes long when the car dropped off the network without closing it.
   */
  car() {
    let ws = null;
    for (const s of this.ctx.getWebSockets()) if (!ws || opened(s) > opened(ws)) ws = s;
    if (!ws) return null;
    if (Date.now() - this.seen(ws) > ONLINE_MS) {
      try { ws.close(1001, "silent"); } catch (e) { /* already closing */ }
      return null;
    }
    return ws;
  }

  seen(ws) {
    const ping = this.ctx.getWebSocketAutoResponseTimestamp(ws);
    return Math.max(ping ? ping.getTime() : 0, opened(ws));
  }

  async webSocketMessage(ws, message) {
    let r;
    try { r = JSON.parse(message); } catch (e) { return; }
    const resolve = this.pending.get(r.id);
    if (resolve) { this.pending.delete(r.id); resolve(r); }
  }

  async webSocketClose(ws, code) {
    await this.ctx.storage.put("lastSeen", this.seen(ws));
    try { ws.close(code === 1005 ? 1000 : code, "bye"); } catch (e) { /* already closed */ }
  }

  async webSocketError(ws) {
    await this.ctx.storage.put("lastSeen", this.seen(ws));
  }
}
