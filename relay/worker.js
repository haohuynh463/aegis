// Relay điều khiển điện thoại: điện thoại giữ WebSocket outbound tới Durable
// Object này; Lead POST /command, Worker chuyển lệnh xuống điện thoại và chờ
// kết quả theo id. Xác thực hai phía bằng secret riêng (PHONE_SECRET cho
// điện thoại, LEAD_SECRET cho Lead), so sánh hằng-thời-gian.
//
// Bản 0.5: kết quả được lưu vào DO storage (result:<id>) trước khi trả cho
// Lead, nên DO bị hibernate/evict giữa chừng không làm mất kết quả — Lead
// lấy lại bằng GET /result?id=. Điện thoại gửi kết quả lớn bằng HTTPS POST
// /result (nhanh hơn chia frame WebSocket); frame chunk cũ vẫn được hỗ trợ
// làm dự phòng và có đo thời gian từng chặng (_diag) để chẩn đoán.

function timingSafeEqual(a, b) {
  if (typeof a !== "string" || typeof b !== "string") return false;
  const ea = new TextEncoder().encode(a);
  const eb = new TextEncoder().encode(b);
  if (ea.length !== eb.length) return false;
  let diff = 0;
  for (let i = 0; i < ea.length; i++) diff |= ea[i] ^ eb[i];
  return diff === 0;
}

// Secret rỗng/thiếu = fail-closed: timingSafeEqual("","") là true
// nên không có guard này thì relay mở toang khi env chưa cấu hình.
function secretOk(request, secret) {
  const token = bearer(request);
  return typeof secret === "string" && secret.length > 0
    && token.length > 0 && timingSafeEqual(token, secret);
}

function bearer(request) {
  const h = request.headers.get("authorization") || "";
  return h.startsWith("Bearer ") ? h.slice(7) : "";
}

function isPlainObject(v) {
  return v !== null && typeof v === "object" && !Array.isArray(v);
}
function validId(id) {
  return typeof id === "string" && id.length > 0 && id.length <= 128;
}

function json(obj, status = 200) {
  return new Response(JSON.stringify(obj), {
    status,
    headers: { "content-type": "application/json" },
  });
}

export class Relay {
  constructor(state, env) {
    this.state = state;
    this.env = env;
    this.pending = new Map(); // id -> {resolve, timer, promise, socket}
    this.chunks = new Map(); // id -> {parts, received, total, firstAt, times}
    // Kết quả đã xong theo id: replay cùng id trả kết quả lưu,
    // không gửi lại xuống điện thoại (không lặp thao tác).
    this.completed = new Map(); // id -> {msg, at}
    // Chuỗi ghi storage theo id: tombstone timeout/disconnect và
    // kết quả thật đến sau ghi đúng thứ tự enqueue, kết quả thật
    // luôn ghi đè tombstone, không bị tombstone ghi chậm đè ngược.
    this.persistChains = new Map(); // id -> Promise
  }

  phoneSocket() {
    // Chỉ socket OPEN mới là điện thoại thật: socket stale/closing/
    // closed còn trong getWebSockets thì coi như offline (null),
    // không gửi lệnh vào socket chết rồi chờ timeout.
    const sockets = this.state.getWebSockets("phone")
      .filter((ws) => ws.readyState === undefined || ws.readyState === 1);
    return sockets.length ? sockets[sockets.length - 1] : null;
  }

  cacheCompleted(msg) {
    if (!msg || !msg.id) return;
    this.completed.delete(msg.id);
    this.completed.set(msg.id, { msg, at: Date.now() });
    while (this.completed.size > 64) {
      const eldest = this.completed.keys().next().value;
      this.completed.delete(eldest);
    }
  }

  async storedResult(id) {
    const hit = this.completed.get(id);
    // Wrapper/cache id phải khớp id hỏi (Debug FAIL vòng 3): trả
    // msg id khác là trả kết quả lệnh khác cho replay/poll.
    if (hit && hit.msg && hit.msg.id === id
        && Date.now() - hit.at < 600000) return hit.msg;
    if (hit) this.completed.delete(id);
    try {
      const raw = await this.state.storage.get("result:" + id);
      if (!raw) return null;
      const parsed = JSON.parse(raw);
      // Wrapper chunked {_storedAt,chunks,len}: kết quả lớn chia
      // nhiều value <=100k, replay sau DO restart/evict vẫn trả
      // kết quả lưu, không gửi lại lệnh xuống điện thoại.
      if (parsed && Number.isInteger(parsed.chunks)
          && parsed.chunks > 0 && parsed._storedAt) {
        if (Date.now() - parsed._storedAt >= 600000) {
          await this.state.storage.delete("result:" + id);
          for (let i = 0; i < parsed.chunks; i++)
            await this.state.storage.delete("result:" + id + "#" + i);
          return null;
        }
        // Manifest id (nếu có) + msg ghép id đều phải khớp id hỏi;
        // lệch là wrapper hỏng/giả: xóa, không trả kết quả lệnh
        // khác, không cache dưới id lạ.
        if (parsed.id !== undefined && parsed.id !== id) {
          await this.state.storage.delete("result:" + id);
          for (let i = 0; i < parsed.chunks; i++)
            await this.state.storage.delete("result:" + id + "#" + i);
          return null;
        }
        let joined = "";
        for (let i = 0; i < parsed.chunks; i++) {
          const part = await this.state.storage.get(
            "result:" + id + "#" + i);
          if (typeof part !== "string") return null;
          joined += part;
        }
        if (parsed.len !== undefined && joined.length !== parsed.len)
          return null;
        const msg = JSON.parse(joined);
        if (!isPlainObject(msg) || msg.id !== id) {
          await this.state.storage.delete("result:" + id);
          for (let i = 0; i < parsed.chunks; i++)
            await this.state.storage.delete("result:" + id + "#" + i);
          return null;
        }
        this.cacheCompleted(msg);
        return msg;
      }
      // Wrapper mới {_storedAt,msg}; raw cũ là msg trực tiếp.
      const msg = parsed && parsed.msg && parsed._storedAt
        ? parsed.msg : parsed;
      const at = parsed && parsed._storedAt ? parsed._storedAt : 0;
      if (at && Date.now() - at >= 600000) {
        await this.state.storage.delete("result:" + id);
        return null;
      }
      if (!isPlainObject(msg) || msg.id !== id) {
        await this.state.storage.delete("result:" + id);
        return null;
      }
      this.cacheCompleted(msg);
      return msg;
    } catch (e) { return null; }
  }

  // Ghi storage theo chuỗi thứ tự từng id (xem persistChains).
  enqueuePersist(msg) {
    const prev = this.persistChains.get(msg.id) || Promise.resolve();
    const cur = prev.then(() => this.persistMsgNow(msg))
      .catch(() => {});
    this.persistChains.set(msg.id, cur);
    cur.then(() => {
      if (this.persistChains.get(msg.id) === cur)
        this.persistChains.delete(msg.id);
    });
    return cur;
  }

  // Tombstone timeout/disconnect: lệnh có thể đã chạy nên replay
  // cùng id tuyệt đối không gửi lại, KỂ CẢ sau DO restart/evict.
  // Bản cũ chỉ cache RAM nên restart là replay chạy lại thao tác.
  // Persist xong mới resolve cho Lead (caller chờ hàm này).
  async tombstone(out) {
    this.cacheCompleted(out);
    await this.enqueuePersist(out);
  }

  async persistMsgNow(msg) {
      try {
        const raw = JSON.stringify({ _storedAt: Date.now(), msg });
        if (raw.length < 120000) {
          await this.state.storage.put("result:" + msg.id, raw);
          return;
        }
        // Kết quả lớn: chia chunk storage (mỗi value <100k) +
        // manifest, replay sau restart/evict không gửi lại lệnh.
        // Quá 8MB: lưu tombstone nhỏ đã-thực-thi, replay trả
        // tombstone thay vì chạy lại thao tác.
        const body = JSON.stringify(msg);
        if (body.length > 8000000) {
          await this.state.storage.put("result:" + msg.id,
            JSON.stringify({ _storedAt: Date.now(), msg: {
              id: msg.id, ok: false,
              error: "result_too_large_already_executed_no_replay",
              deduplicated: true } }));
          return;
        }
        const CH = 100000;
        const chunks = Math.ceil(body.length / CH);
        for (let i = 0; i < chunks; i++)
          await this.state.storage.put("result:" + msg.id + "#" + i,
            body.slice(i * CH, (i + 1) * CH));
        await this.state.storage.put("result:" + msg.id,
          JSON.stringify({ _storedAt: Date.now(), id: msg.id, chunks,
                           len: body.length }));
      } catch (e) { /* storage lỗi: cache RAM còn giữ replay gần */ }
  }

  async storeResult(msg) {
    if (!isPlainObject(msg) || !validId(msg.id)) return;
    // Lưu kết quả cho replay/poll kể cả khi còn pending: cache RAM
    // ngay + storage nền (waitUntil, không chặn đường nóng; ghi
    // storage trước resolve đo thật gây kẹt/chậm hàng chục giây).
    this.cacheCompleted(msg);
    const persist = this.enqueuePersist(msg);
    const p = this.pending.get(msg.id);
    if (p) {
      clearTimeout(p.timer);
      this.pending.delete(msg.id);
      p.resolve(msg);
      if (this.state.waitUntil) this.state.waitUntil(persist);
      return;
    }
    // Không còn pending (Lead đã ngắt/timeout/DO restart): chờ ghi
    // xong để Lead poll/replay lấy lại được.
    await persist;
  }

  async fetch(request) {
    const url = new URL(request.url);

    if (url.pathname === "/ws") {
      if (!secretOk(request, this.env.PHONE_SECRET)) {
        return json({ ok: false, error: "bad_phone_secret" }, 401);
      }
      if (request.headers.get("upgrade") !== "websocket") {
        return json({ ok: false, error: "expected_websocket" }, 426);
      }
      for (const old of this.state.getWebSockets("phone")) {
        try { old.close(4000, "replaced"); } catch (e) {}
      }
      const pair = new WebSocketPair();
      const [client, server] = Object.values(pair);
      this.state.acceptWebSocket(server, ["phone"]);
      server.send(JSON.stringify({ type: "hello", ts: Date.now() }));
      return new Response(null, { status: 101, webSocket: client });
    }

    // Điện thoại upload kết quả lớn qua HTTPS (thay chia frame WebSocket).
    if (url.pathname === "/result" && request.method === "POST") {
      if (!secretOk(request, this.env.PHONE_SECRET)) {
        return json({ ok: false, error: "bad_phone_secret" }, 401);
      }
      const t0 = Date.now();
      let msg;
      try { msg = await request.json(); }
      catch (e) { return json({ ok: false, error: "bad_json" }, 400); }
      if (!isPlainObject(msg) || !validId(msg.id)
          || (msg._diag !== undefined && !isPlainObject(msg._diag)))
        return json({ ok: false, error: "bad_result_body" }, 400);
      msg._diag = Object.assign({}, msg._diag, {
        uploadMs: Date.now() - t0,
        workerUploadStartAt: t0,
        via: "https-upload",
      });
      await this.storeResult(msg);
      return json({ ok: true, id: msg.id });
    }

    // Điện thoại upload ảnh nhị phân (nhỏ hơn base64 25% trên chặng
    // điện thoại -> relay); Worker đóng gói lại thành result base64 cho Lead.
    if (url.pathname === "/result-binary" && request.method === "POST") {
      if (!secretOk(request, this.env.PHONE_SECRET)) {
        return json({ ok: false, error: "bad_phone_secret" }, 401);
      }
      const t0 = Date.now();
      if (!validId(request.headers.get("x-result-id") || ""))
        return json({ ok: false, error: "bad_result_id" }, 400);
      const buf = new Uint8Array(await request.arrayBuffer());
      let bin = "";
      for (let i = 0; i < buf.length; i += 32768) {
        bin += String.fromCharCode.apply(null, buf.subarray(i, i + 32768));
      }
      const msg = {
        id: request.headers.get("x-result-id") || "",
        ok: true,
        result: {
          ok: true,
          format: request.headers.get("x-format") || "jpeg",
          width: Number(request.headers.get("x-width") || 0),
          height: Number(request.headers.get("x-height") || 0),
          bytes: buf.length,
          base64: btoa(bin),
        },
        _diag: {
          via: "binary-upload",
          uploadMs: Date.now() - t0,
          workerUploadStartAt: t0,
          dispatchMs: Number(request.headers.get("x-dispatch-ms") || 0),
          uploadStartAt: Number(request.headers.get("x-upload-start-at") || 0),
        },
      };
      await this.storeResult(msg);
      return json({ ok: true, id: msg.id, bytes: buf.length });
    }

    // Lead lấy kết quả đã lưu (khi /command bị ngắt do DO hibernate).
    if (url.pathname === "/result" && request.method === "GET") {
      if (!secretOk(request, this.env.LEAD_SECRET)) {
        return json({ ok: false, error: "bad_lead_secret" }, 401);
      }
      const id = url.searchParams.get("id") || "";
      if (!validId(id))
        return json({ ok: false, error: "bad_result_id" }, 400);
      const msg = await this.storedResult(id);
      if (!msg) return json({ ok: false, error: "pending", id }, 202);
      // Không xóa sau poll: replay /command cùng id vẫn phải trả
      // kết quả lưu thay vì gửi lại; TTL 10 phút tự dọn khi đọc.
      return json(msg);
    }

    if (url.pathname === "/command" && request.method === "POST") {
      if (!secretOk(request, this.env.LEAD_SECRET)) {
        return json({ ok: false, error: "bad_lead_secret" }, 401);
      }
      let cmd;
      try { cmd = await request.json(); }
      catch (e) { return json({ ok: false, error: "bad_json" }, 400); }
      if (!isPlainObject(cmd)
          || (cmd.id !== undefined && !validId(cmd.id))
          || (cmd.method !== undefined && typeof cmd.method !== "string")
          || (cmd.path !== undefined && typeof cmd.path !== "string")
          || (cmd.query !== undefined && !isPlainObject(cmd.query))
          || (cmd.body !== undefined && cmd.body !== null
              && !isPlainObject(cmd.body)))
        return json({ ok: false, error: "bad_command_body" }, 400);
      // timeoutMs kiểu chặt: chuỗi/bool/NaN/object/âm/tràn bị
      // từ chối 400, không coerce thành timeout lạ/immediate.
      if (cmd.timeoutMs !== undefined
          && (!Number.isInteger(cmd.timeoutMs)
              || cmd.timeoutMs < 1000 || cmd.timeoutMs > 170000))
        return json({ ok: false, error: "bad_timeout_ms" }, 400);
      const id = cmd.id || crypto.randomUUID();
      const timeoutMs = cmd.timeoutMs === undefined
        ? 60000 : cmd.timeoutMs;
      const t0 = Date.now();
      // Dedupe: gửi lại cùng cmd id khi đang pending thì chờ cùng
      // kết quả, không gửi lại xuống điện thoại (không lặp thao tác).
      const existing = this.pending.get(id);
      if (existing && existing.promise) {
        const dup = await existing.promise;
        return json({ ...dup, deduplicated: true,
          _relayMs: Date.now() - t0 }, 200);
      }
      // Claim pending đồng bộ TRƯỚC mọi await (storage/phone):
      // hai replay đồng thời không cùng lọt qua rồi gửi hai lần.
      let resolveFn;
      const promise = new Promise((resolve) => { resolveFn = resolve; });
      const entry = { resolve: resolveFn, timer: null, promise,
                      socket: null };
      this.pending.set(id, entry);
      const finish = (out, cache) => {
        if (entry.timer) clearTimeout(entry.timer);
        if (this.pending.get(id) === entry) this.pending.delete(id);
        if (cache) this.cacheCompleted(out);
        resolveFn(out);
        return out;
      };
      // Replay sau khi đã xong (kể cả DO restart, kết quả trong
      // storage): trả kết quả lưu, tuyệt đối không gửi lại.
      const stored = await this.storedResult(id);
      if (stored) {
        const out = finish(stored, true);
        return json({ ...out, deduplicated: true,
          _relayMs: Date.now() - t0 }, 200);
      }
      const phone = this.phoneSocket();
      if (!phone) {
        // Chưa gửi đi: không cache, replay sau khi điện thoại nối
        // lại vẫn gửi được.
        finish({ ok: false, error: "phone_offline", id }, false);
        return json({ ok: false, error: "phone_offline", id }, 503);
      }
      entry.socket = phone;
      const result = await new Promise((resolve) => {
        entry.timer = setTimeout(() => {
          // Timeout: lệnh có thể vẫn chạy trên điện thoại. Claim
          // pending trước, persist tombstone vào storage rồi mới
          // resolve: DO restart sau timeout replay vẫn không gửi
          // lại; kết quả thật đến trong lúc persist ghi đè cả
          // cache lẫn storage (chuỗi persist theo id).
          (async () => {
            if (this.pending.get(id) !== entry) return;
            this.pending.delete(id);
            const out = { ok: false, error: "phone_timeout", id };
            await this.tombstone(out);
            resolveFn(out);
            resolve(out);
          })();
        }, timeoutMs);
        entry.resolve = (v) => { resolveFn(v); resolve(v); };
        try {
          phone.send(JSON.stringify({
            id,
            method: cmd.method || "GET",
            path: cmd.path || "/status",
            query: cmd.query || {},
            body: cmd.body || null,
            sentAt: t0,
          }));
        } catch (e) {
          // Gửi thất bại = chưa chạy: không cache kết quả này.
          const out = { ok: false, error: "phone_send_failed", id };
          finish(out, false);
          resolve(out);
        }
      });
      result._relayMs = Date.now() - t0;
      return json(result, result.ok === false && result.error === "phone_timeout" ? 504 : 200);
    }

    // Hook phía Lead poll metadata việc lạ (không có nội dung yêu cầu/secret).
    if (url.pathname === "/lead-pending" && request.method === "GET") {
      // Metadata việc lạ vẫn là dữ kiện của Hào: chỉ Lead có secret
      // mới poll được, không để endpoint công khai lộ id/thời điểm.
      if (!secretOk(request, this.env.LEAD_SECRET)) {
        return json({ ok: false, error: "bad_lead_secret" }, 401);
      }
      const raw = await this.state.storage.get("leadPending");
      if (!raw) return json({ ok: true, pending: false });
      let ev;
      try { ev = JSON.parse(raw); } catch (e) { ev = null; }
      if (!isPlainObject(ev) || !validId(ev.id))
        return json({ ok: true, pending: false });
      return json({ ok: true, pending: true, id: ev.id, at: ev.at,
        status: ev.status || "waiting_ack", ackAt: ev.ackAt || 0,
        reason: ev.reason || "no_playbook", receivedAt: ev.receivedAt || 0 });
    }

    if (url.pathname === "/health") {
      // Health cũng cần secret (phone hoặc lead): không lộ trạng
      // thái kết nối điện thoại cho người ngoài.
      if (!secretOk(request, this.env.PHONE_SECRET)
          && !secretOk(request, this.env.LEAD_SECRET)) {
        return json({ ok: false, error: "bad_secret" }, 401);
      }
      return json({ ok: true, phoneConnected: !!this.phoneSocket() });
    }

    return json({ ok: false, error: "not_found" }, 404);
  }

  async webSocketMessage(ws, message) {
    if (typeof message !== "string") return;
    // Socket đã bị thay (reconnect) không được ghi leadPending/
    // kết quả đè socket hiện tại: chỉ socket phone mới nhất nói.
    const current = this.phoneSocket();
    if (!current || current !== ws) return;
    let msg;
    try { msg = JSON.parse(message); } catch (e) { return; }
    if (!isPlainObject(msg)) return;
    if (msg.type === "lead_request") {
      if (!validId(msg.id)) return;
      // Không ghi đè lead_request chưa ack/resolved bằng request
      // khác: giữ request đầu tới khi ack/resolved/hết hạn 30p.
      const rawOld = await this.state.storage.get("leadPending");
      if (rawOld) {
        try {
          const old = JSON.parse(rawOld);
          if (isPlainObject(old) && validId(old.id)
              && old.id !== msg.id
              && Date.now() - (old.receivedAt || old.at || 0)
                   < 1800000)
            return;
        } catch (e) { /* pending hỏng: ghi mới thay thế */ }
      }
      await this.state.storage.put("leadPending", JSON.stringify({
        id: msg.id,
        at: Number.isFinite(msg.at) ? msg.at : Date.now(),
        status: "waiting_ack", ackAt: 0,
        reason: typeof msg.reason === "string"
          ? msg.reason : "no_playbook",
        receivedAt: Date.now(),
      }));
      return;
    }
    if (msg.type === "lead_ack" && validId(msg.id)) {
      const raw = await this.state.storage.get("leadPending");
      if (raw) {
        let ev;
        try { ev = JSON.parse(raw); } catch (e) { return; }
        if (isPlainObject(ev) && ev.id === msg.id) {
          ev.status = "acked"; ev.ackAt = msg.ackAt || Date.now();
          await this.state.storage.put("leadPending", JSON.stringify(ev));
        }
      }
      return;
    }
    if (msg.type === "lead_resolved" && validId(msg.id)) {
      const raw = await this.state.storage.get("leadPending");
      if (raw) {
        try {
          const ev = JSON.parse(raw);
          if (isPlainObject(ev) && ev.id === msg.id)
            await this.state.storage.delete("leadPending");
        } catch (e) {
          await this.state.storage.delete("leadPending");
        }
      }
      return;
    }
    if (msg.type === "ping") {
      try { ws.send(JSON.stringify({ type: "pong", ts: Date.now() })); } catch (e) {}
      return;
    }
    if (msg.type === "chunk") {
      if (!validId(msg.id)) return;
      if (!Number.isInteger(msg.total) || msg.total < 1
          || msg.total > 10000 || !Number.isInteger(msg.seq)
          || msg.seq < 0 || msg.seq >= msg.total
          || typeof msg.data !== "string") return;
      const now = Date.now();
      // Chunk hết hạn (>120s) + dọn acc cũ: phần stale không
      // ghép với lượt mới, map không phình vô hạn.
      for (const [cid, c] of [...this.chunks]) {
        if (now - c.firstAt > 120000) this.chunks.delete(cid);
      }
      if (this.chunks.size > 64 && !this.chunks.has(msg.id)) return;
      let acc = this.chunks.get(msg.id);
      if (acc && acc.total !== msg.total) {
        // Chunk replay với total khác: bỏ acc cũ, không trộn phần
        // của hai lượt thành JSON hỏng/kết quả sai.
        this.chunks.delete(msg.id);
        acc = null;
      }
      if (!acc) {
        acc = { parts: new Array(msg.total), received: 0, total: msg.total,
                firstAt: now, times: [] };
        this.chunks.set(msg.id, acc);
      }
      if (acc.parts[msg.seq] !== undefined) {
        // Chunk trùng: giữ phần đầu, trùng khác nội dung không
        // ghi đè làm hỏng JSON/kết quả.
        return;
      }
      acc.received++;
      acc.parts[msg.seq] = msg.data;
      acc.times.push(now - acc.firstAt);
      if (acc.received >= acc.total) {
        const chunkId = msg.id;
        this.chunks.delete(chunkId);
        try { msg = JSON.parse(acc.parts.join("")); }
        catch (e) { return; }
        // Id trong JSON ghép phải khớp id của chunk frame: lệch
        // là giả kết quả cho lệnh khác, reject không store.
        if (!isPlainObject(msg) || msg.id !== chunkId
            || (msg._diag !== undefined && !isPlainObject(msg._diag)))
          return;
        msg._diag = Object.assign({}, msg._diag, {
          via: "ws-chunk",
          chunkCount: acc.total,
          chunkSpanMs: now - acc.firstAt,
          chunkTimesMs: acc.times,
        });
      } else return;
    } else if (msg.type !== undefined) {
      // Type lạ không được rơi xuống storeResult giả kết quả.
      return;
    }
    if (!validId(msg.id)) return;
    await this.storeResult(msg);
  }

  async webSocketClose(ws, code, reason) {
    // Chỉ kết thúc pending đã gửi qua CHÍNH socket vừa đóng. Socket
    // cũ đóng muộn (sau khi socket mới đã nhận lệnh) không clear
    // pending của socket mới; còn socket phone khác thì giữ nguyên.
    const others = this.state.getWebSockets("phone")
      .filter((s) => s !== ws);
    const outs = [];
    for (const [id, p] of [...this.pending]) {
      const mine = p.socket ? p.socket === ws : others.length === 0;
      if (!mine) continue;
      clearTimeout(p.timer);
      this.pending.delete(id);
      outs.push([p, { ok: false, error: "phone_disconnected", id }]);
    }
    // Lệnh có thể đã chạy trước khi đứt: persist tombstone vào
    // storage TRƯỚC resolve để DO restart replay không gửi lại;
    // kết quả thật upload sau ghi đè cache/storage theo chuỗi.
    await Promise.all(outs.map(([, out]) => this.tombstone(out)));
    for (const [p, out] of outs) p.resolve(out);
  }

  async webSocketError(ws, error) {
    await this.webSocketClose(ws, 1011, "error");
  }
}

export default {
  async fetch(request, env) {
    try {
      const id = env.RELAY.idFromName("hao-phone");
      const stub = env.RELAY.get(id);
      return await stub.fetch(request);
    } catch (e) {
      return json({ ok: false, error: "relay_exception", detail: String(e && e.message || e) }, 500);
    }
  },
};
