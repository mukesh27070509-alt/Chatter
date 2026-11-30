// Chatter relay: zero dependencies. Run: node server.js
const http = require('http');
const fs = require('fs');
const path = require('path');
const crypto = require('crypto');
const uploadDir = path.join(__dirname, 'uploads');
fs.mkdirSync(uploadDir, { recursive: true });
const PORT = process.env.PORT || 3000;
const streams = new Map(); // user -> Set(res)
const queue = new Map();   // user -> [event] waiting for the user to come online
const usersFile = path.join(__dirname, 'users.json');
const reportsFile = path.join(__dirname, 'reports.json');
let reports = [];
try { reports = JSON.parse(fs.readFileSync(reportsFile, 'utf8')); } catch (_) { reports = []; }
let users = {};
try { users = JSON.parse(fs.readFileSync(usersFile, 'utf8')); } catch (_) { users = {}; }
const saveUsers = () => fs.writeFileSync(usersFile, JSON.stringify(users, null, 2), { mode: 0o600 });
const tokenHash = token => crypto.createHash('sha256').update(String(token)).digest('hex');
const passwordHash = (password, salt) => crypto.scryptSync(password, salt, 64).toString('hex');
let seq = 0;
const norm = s => String(s || '').toLowerCase().replace(/^@/, '').replace(/[^a-z0-9_.-]/g, '').slice(0, 32);
const auth = (u, k) => { if (!u || !k || !users[u]) return false; const a = Buffer.from(users[u].tokenHash || ''), b = Buffer.from(tokenHash(k)); return a.length === b.length && crypto.timingSafeEqual(a, b); };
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
  req.on('data', d => { b += d; if (b.length > 18 * 1024 * 1024) req.destroy(); });
  req.on('end', () => { try { cb(JSON.parse(b)); } catch (e) { json(res, 400, { error: 'Bad request' }); } });
};

http.createServer((req, res) => {
  const u = new URL(req.url, 'http://x');
  if ((u.pathname === '/register' || u.pathname === '/login') && req.method === 'POST') {
    return readJson(req, res, j => {
      const username = norm(j.username);
      const password = String(j.password || '');
      if (!/^[a-z0-9_.-]{3,32}$/.test(username)) return json(res, 400, { error: 'Username must be 3–32 characters (letters, numbers, . _ -).' });
      if (password.length < 8 || password.length > 128) return json(res, 400, { error: 'Password must be 8–128 characters.' });
      if (u.pathname === '/register') {
        if (users[username]) return json(res, 409, { error: 'That username is already registered.' });
        const salt = crypto.randomBytes(16).toString('hex');
        users[username] = { salt, passwordHash: passwordHash(password, salt), tokenHash: '' };
      } else {
        const account = users[username];
        if (!account) return json(res, 401, { error: 'Incorrect username or password.' });
        const actual = Buffer.from(passwordHash(password, account.salt), 'hex');
        const expected = Buffer.from(account.passwordHash, 'hex');
        if (actual.length !== expected.length || !crypto.timingSafeEqual(actual, expected)) return json(res, 401, { error: 'Incorrect username or password.' });
      }
      const token = crypto.randomBytes(32).toString('hex');
      users[username].tokenHash = tokenHash(token);
      try { saveUsers(); } catch (_) { return json(res, 500, { error: 'Could not save account. Check server storage permissions.' }); }
      return json(res, 200, { ok: true, username, token });
    });
  }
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
  if (u.pathname === '/upload' && req.method === 'POST') {
    return readJson(req, res, j => {
      const from = norm(j.from);
      if (!auth(from, j.key)) return json(res, 403, { error: 'Not allowed' });
      const data = String(j.data || '');
      if (!data || data.length > 16 * 1024 * 1024) return json(res, 413, { error: 'File too large (12 MB maximum)' });
      const ext = path.extname(String(j.name || '')).replace(/[^.a-zA-Z0-9]/g, '').slice(0, 12);
      const id = crypto.randomBytes(16).toString('hex');
      const file = id + ext;
      try {
        fs.writeFileSync(path.join(uploadDir, file), Buffer.from(data, 'base64'));
        json(res, 200, { ok: true, path: '/uploads/' + file });
      } catch (_) { json(res, 500, { error: 'Could not save attachment' }); }
    });
  }
  if (u.pathname.startsWith('/uploads/')) {
    const name = path.basename(u.pathname);
    const file = path.join(uploadDir, name);
    if (!fs.existsSync(file)) { res.writeHead(404); return res.end('Not found'); }
    const ext = path.extname(file).toLowerCase();
    const types = { '.jpg':'image/jpeg', '.jpeg':'image/jpeg', '.png':'image/png', '.webp':'image/webp', '.mp4':'video/mp4', '.m4v':'video/mp4', '.pdf':'application/pdf', '.mp3':'audio/mpeg', '.m4a':'audio/mp4', '.aac':'audio/aac', '.ogg':'audio/ogg', '.wav':'audio/wav', '.doc':'application/msword', '.docx':'application/vnd.openxmlformats-officedocument.wordprocessingml.document', '.txt':'text/plain' };
    res.writeHead(200, { 'Content-Type': types[ext] || 'application/octet-stream', 'Content-Length': fs.statSync(file).size });
    return fs.createReadStream(file).pipe(res);
  }
  if (u.pathname === '/send' && req.method === 'POST') {
    return readJson(req, res, j => {
      const from = norm(j.from), to = norm(j.to), body = String(j.body || '').slice(0, 4000);
      if (!from || !to || !body) return json(res, 400, { error: 'from, to and body are required' });
      if (!auth(from, j.key)) return json(res, 403, { error: 'Username @' + from + ' is taken by someone else' });
      const cid = Number(j.id); // the sender's message id, shared so both phones can refer to the same message
      const id = Number.isSafeInteger(cid) && cid > 0 ? cid : Date.now() * 1000 + (seq++ % 1000);
      json(res, 200, { ok: true, delivered: deliver(to, { id, from, body, ts: Date.now() }) });
    });
  }
  if (u.pathname === '/report' && req.method === 'POST') {
    return readJson(req, res, j => {
      const from = norm(j.from), target = norm(j.target), reason = String(j.reason || 'Abusive account').slice(0, 500);
      if (!auth(from, j.key)) return json(res, 403, { error: 'Not allowed' });
      if (!target || target === from) return json(res, 400, { error: 'Choose a valid account to report' });
      reports.push({ from, target, reason, createdAt: Date.now() });
      try { fs.writeFileSync(reportsFile, JSON.stringify(reports, null, 2), { mode: 0o600 }); }
      catch (_) { return json(res, 500, { error: 'Could not save report' }); }
      return json(res, 200, { ok: true });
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
