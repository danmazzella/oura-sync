// Receives incremental event batches from the Android app and merges them into the
// open_health oura.db that `oura dashboard` reads. LAN-only; bearer-token auth.
import http from 'node:http';
import fs from 'node:fs';
import os from 'node:os';
import zlib from 'node:zlib';
import crypto from 'node:crypto';
import { execFileSync } from 'node:child_process';
import { DatabaseSync } from 'node:sqlite';

const PORT = Number(process.env.PORT || 8091);
const DB = process.env.OURA_DB || '/opt/code/open_health/data/oura.db';
const OURA_BIN = process.env.OURA_BIN || '/opt/code/open_health/target/release/oura';
const TOKEN = fs.readFileSync(process.env.OURA_UPLOAD_TOKEN_FILE || `${os.homedir()}/.oura-upload-token`, 'utf8').trim();
const MAX_BODY = 32 * 1024 * 1024; // decompressed
const MAX_EVENTS = 10_000;

if (TOKEN.length < 32) throw new Error('upload token must be at least 32 characters');

// Let open_health create its own schema rather than copying it here.
if (!fs.existsSync(DB)) execFileSync(OURA_BIN, ['--db', DB, 'events'], { stdio: 'ignore' });
const db = new DatabaseSync(DB);
db.exec('PRAGMA busy_timeout = 5000');
const insertEvent = db.prepare(`INSERT OR IGNORE INTO events
  (serial, tag, name, ring_timestamp, body, decoded_json, captured_unix) VALUES (?, ?, ?, ?, ?, ?, ?)`);
const upsertDevice = db.prepare(`INSERT INTO device (serial, hardware_id, firmware, api_version, mac, updated_unix)
  VALUES (?, ?, ?, ?, ?, ?) ON CONFLICT(serial) DO UPDATE SET hardware_id = excluded.hardware_id,
  firmware = excluded.firmware, api_version = excluded.api_version, mac = excluded.mac,
  updated_unix = excluded.updated_unix WHERE excluded.updated_unix >= device.updated_unix`);

const authorized = (header = '') => {
  const a = Buffer.from(header), b = Buffer.from(`Bearer ${TOKEN}`);
  return a.length === b.length && crypto.timingSafeEqual(a, b);
};

const str = (v, max) => { if (typeof v !== 'string' || v.length > max) throw new Error('bad string'); return v; };
// Android's JSONObject drops keys whose value is null, so treat missing as null too.
const optStr = (v, max) => (v == null ? null : str(v, max));
const int = (v, min, max) => { if (!Number.isSafeInteger(v) || v < min || v > max) throw new Error('bad integer'); return v; };

function validate(payload) {
  const { events, device = [] } = payload ?? {};
  if (!Array.isArray(events) || events.length > MAX_EVENTS || !Array.isArray(device) || device.length > 16) throw new Error('bad batch');
  return {
    events: events.map((e) => {
      const body = Buffer.from(str(e.body, 8192), 'base64');
      return [str(e.serial, 64), int(e.tag, 0, 255), str(e.name, 64), int(e.ring_timestamp, 0, 2 ** 53 - 1),
        body, optStr(e.decoded_json, 256 * 1024), int(e.captured_unix, 0, 2 ** 53 - 1)];
    }),
    device: device.map((d) => [str(d.serial, 64), optStr(d.hardware_id, 64), optStr(d.firmware, 64),
      optStr(d.api_version, 64), optStr(d.mac, 64), int(d.updated_unix, 0, 2 ** 53 - 1)]),
  };
}

function store({ events, device }) {
  let inserted = 0;
  db.exec('BEGIN');
  try {
    for (const d of device) upsertDevice.run(...d);
    for (const e of events) inserted += Number(insertEvent.run(...e).changes);
    db.exec('COMMIT');
  } catch (err) {
    db.exec('ROLLBACK');
    throw err;
  }
  // Fold the WAL into oura.db so the dashboard's mtime-based cache sees the change.
  db.exec('PRAGMA wal_checkpoint(TRUNCATE)');
  return inserted;
}

function readBody(req) {
  return new Promise((resolve, reject) => {
    const src = req.headers['content-encoding'] === 'gzip' ? req.pipe(zlib.createGunzip()) : req;
    const chunks = [];
    let size = 0;
    src.on('data', (c) => {
      size += c.length;
      if (size > MAX_BODY) { req.destroy(); reject(new Error('body too large')); } else chunks.push(c);
    });
    src.on('end', () => resolve(Buffer.concat(chunks)));
    src.on('error', reject);
  });
}

const server = http.createServer(async (req, res) => {
  const reply = (code, obj) => { res.writeHead(code, { 'content-type': 'application/json' }); res.end(JSON.stringify(obj)); };
  if (req.method !== 'POST' || req.url !== '/events') return reply(404, { error: 'not found' });
  if (!authorized(req.headers.authorization)) return reply(401, { error: 'unauthorized' });
  let batch;
  try {
    batch = validate(JSON.parse(await readBody(req)));
  } catch (err) {
    return reply(400, { error: err.message });
  }
  try {
    const inserted = store(batch);
    console.log(`${new Date().toISOString()} ${batch.events.length} events, ${inserted} new`);
    reply(200, { received: batch.events.length, inserted });
  } catch (err) {
    console.error(err);
    reply(500, { error: 'storage failed' });
  }
});

server.listen(PORT, '0.0.0.0', () => console.log(`oura upload listening on :${PORT}, db ${DB}`));
