// Chatter relay: zero dependencies. Run: node server.js
const http = require('http');
const PORT = process.env.PORT || 3000;
const streams = new Map(); // user -> Set(res)
const queue = new Map();   // user -> [event] waiting for the user to come online
const owners = new Map();  // user -> secret key (first app to use a name owns it)
let seq = 0;
const norm = s => String(s || '').toLowerCase().replace(/^@/, '').replace(/[^a-z0-9_.-]/g, '').slice(0, 32);
const auth = (u, k) => { if (!u || !k) return false; const o = owners.get(u); if (!o) { owners.set(u, k); return true; } return o === k; };
const push = (res, m) => res.write('data: ' + JSON.stringify(m) + '\n\n');
const json = (res, code, obj) => { res.writeHead(code, { 'Content-Type': 'application/json' }); res.end(JSON.stringify(obj)); };
const deliver = (to, m) => {
  const live = [...(streams.get(to) || [])];
  if (live.length) { live.forEach(r => push(r, m)); return true; }
  const q = queue.get(to) || []; q.push(m); if (q.length > 500) q.shift(); queue.set(to, q);
  return false;
};
const readJson = (req, res, cb) => {
  let b = '';
  req.on('data', d => { b += d; if (b.length > 20000) req.destroy(); });
  req.on('end', () => { try { cb(JSON.parse(b)); } catch (e) { json(res, 400, { error: 'Bad request' }); } });
};

http.createServer((req, res) => {
  const u = new URL(req.url, 'http://x');
  if (u.pathname === '/stream') {
    const user = norm(u.searchParams.get('user'));
    if (!auth(user, u.searchParams.get('key'))) return json(res, 403, { error: 'Username taken' });
    res.writeHead(200, { 'Content-Type': 'text/event-stream', 'Cache-Control': 'no-cache', 'Connection': 'keep-alive', 'X-Accel-Buffering': 'no' });
    res.write(':ok\n\n');
    (queue.get(user) || []).forEach(m => push(res, m)); queue.delete(user);
    if (!streams.has(user)) streams.set(user, new Set());
    streams.get(user).add(res);
    const ka = setInterval(() => res.write(':ka\n\n'), 20000);
    req.on('close', () => { clearInterval(ka); streams.get(user).delete(res); });
    return;
  }
  if (u.pathname === '/send' && req.method === 'POST') {
    return readJson(req, res, j => {
      const from = norm(j.from), to = norm(j.to), body = String(j.body || '').slice(0, 4000);
      if (!from || !to || !body) return json(res, 400, { error: 'from, to and body are required' });
      if (!auth(from, j.key)) return json(res, 403, { error: 'Username @' + from + ' is taken by someone else' });
      const cid = Number(j.id); // the sender's message id, shared so both phones can refer to the same message
      const id = Number.isSafeInteger(cid) && cid > 0 ? cid : Date.now() * 1000 + (seq++ % 1000);
      json(res, 200, { ok: true, delivered: deliver(to, { id, from, body, ts: Date.now(), rid: Number(j.rid) || 0, rq: String(j.rq || '').slice(0, 200), rm: !!j.rm }) });
    });
  }
  if (u.pathname === '/delete' && req.method === 'POST') { // delete a message on the other phone too
    return readJson(req, res, j => {
      const from = norm(j.from), to = norm(j.to), id = Number(j.id);
      if (!from || !to || !Number.isSafeInteger(id)) return json(res, 400, { error: 'from, to and id are required' });
      if (!auth(from, j.key)) return json(res, 403, { error: 'Not allowed' });
      deliver(to, { type: 'del', id, from });
      json(res, 200, { ok: true });
    });
  }
  res.writeHead(200, { 'Content-Type': 'text/plain' });
  res.end('Chatter relay is running');
}).listen(PORT, () => console.log('Listening on ' + PORT));
