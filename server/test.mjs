// node --test server/test.mjs   (needs OURA_BIN pointing at a built `oura` CLI)
import { test, before, after } from 'node:test';
import assert from 'node:assert/strict';
import { spawn } from 'node:child_process';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import zlib from 'node:zlib';
import { DatabaseSync } from 'node:sqlite';

const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'oura-upload-'));
const DB = path.join(dir, 'oura.db');
const TOKEN = 'x'.repeat(40);
const PORT = 18091;
let proc;

before(async () => {
  fs.writeFileSync(path.join(dir, 'token'), TOKEN);
  proc = spawn(process.execPath, [new URL('./upload.mjs', import.meta.url).pathname], {
    env: { ...process.env, PORT, OURA_DB: DB, OURA_UPLOAD_TOKEN_FILE: path.join(dir, 'token') },
    stdio: ['ignore', 'pipe', 'inherit'],
  });
  await new Promise((resolve) => proc.stdout.once('data', resolve));
});
after(() => { proc.kill(); fs.rmSync(dir, { recursive: true, force: true }); });

const post = (body, token = TOKEN) => fetch(`http://127.0.0.1:${PORT}/events`, {
  method: 'POST',
  headers: { authorization: `Bearer ${token}`, 'content-encoding': 'gzip' },
  body: zlib.gzipSync(JSON.stringify(body)),
});
const ev = (ts) => ({ serial: 'S1', tag: 0x46, name: 'temp_event', ring_timestamp: ts,
  body: Buffer.from([0x10, 0x0d]).toString('base64'), decoded_json: '{"c":33.44}', captured_unix: 1_700_000_000 });
const batch = { device: [{ serial: 'S1', hardware_id: 'ORE_06', firmware: '2.8.9', api_version: '2.0.0', mac: 'a0', updated_unix: 1 }], events: [ev(1), ev(2)] };

test('inserts new events and dedupes a resend', async () => {
  let r = await post(batch);
  assert.equal(r.status, 200);
  assert.deepEqual(await r.json(), { received: 2, inserted: 2 });
  r = await post({ ...batch, events: [ev(2), ev(3)] });
  assert.deepEqual(await r.json(), { received: 2, inserted: 1 });
  const db = new DatabaseSync(DB, { readOnly: true });
  assert.equal(db.prepare('SELECT COUNT(*) n FROM events').get().n, 3);
  assert.equal(db.prepare('SELECT firmware FROM device').get().firmware, '2.8.9');
  db.close();
});

test('accepts device rows with missing optional fields', async () => {
  const r = await post({ device: [{ serial: 'S2', updated_unix: 2 }], events: [{ ...ev(4), serial: 'S2' }] });
  assert.equal(r.status, 200);
});

test('rejects a wrong token', async () => {
  assert.equal((await post(batch, 'y'.repeat(40))).status, 401);
});

test('rejects malformed batches without storing anything', async () => {
  assert.equal((await post({ events: [{ ...ev(9), tag: 999 }] })).status, 400);
  assert.equal((await post({ events: 'nope' })).status, 400);
  const db = new DatabaseSync(DB, { readOnly: true });
  assert.equal(db.prepare('SELECT COUNT(*) n FROM events WHERE ring_timestamp = 9').get().n, 0);
  db.close();
});
