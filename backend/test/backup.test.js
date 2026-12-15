import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, readdirSync, writeFileSync, existsSync, readFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { DatabaseSync } from 'node:sqlite';
import { openDb } from '../src/db.js';
import { runBackup, restoreBackup, encrypt, decrypt } from '../src/backup.js';

test('encrypt/decrypt roundtrip, wrong passphrase fails', () => {
  const blob = encrypt(Buffer.from('secret'), 'pw');
  assert.equal(decrypt(blob, 'pw').toString(), 'secret');
  assert.throws(() => decrypt(blob, 'nope'), /wrong passphrase/);
});

test('backup then restore returns identical data; upload cmd gets the file', () => {
  const dir = mkdtempSync(join(tmpdir(), 'bk-test-'));
  const db = openDb(join(dir, 'live.db'));
  db.prepare("INSERT INTO users (mc_uuid, balance, server_seed, client_seed) VALUES ('u1', 1234, 's', 'c')").run();
  writeFileSync(join(dir, '.env'), 'PLUGIN_KEY=abc\n');
  const uploaded = join(dir, 'uploaded.txt');
  const r = runBackup({
    db, outDir: join(dir, 'out'), passphrase: 'pw', envPath: join(dir, '.env'),
    uploadCmd: `echo "$BACKUP_FILE" > ${uploaded}`, keep: 2,
  });
  assert.ok(r.uploaded);
  assert.equal(readFileSync(uploaded, 'utf8').trim(), r.file);
  assert.ok(!readFileSync(r.file).includes('PLUGIN_KEY'), 'backup must be encrypted');

  const dest = join(dir, 'restored');
  restoreBackup(r.file, 'pw', dest);
  assert.equal(readFileSync(join(dest, '.env'), 'utf8'), 'PLUGIN_KEY=abc\n');
  const row = new DatabaseSync(join(dest, 'blockbet.db')).prepare("SELECT balance FROM users WHERE mc_uuid='u1'").get();
  assert.equal(row.balance, 1234);
});

test('failed upload throws but keeps the local copy; old backups are pruned', () => {
  const dir = mkdtempSync(join(tmpdir(), 'bk-test-'));
  const db = openDb(join(dir, 'live.db'));
  const out = join(dir, 'out');
  assert.throws(() => runBackup({ db, outDir: out, passphrase: 'pw', uploadCmd: 'exit 3' }), /upload command failed/);
  assert.equal(readdirSync(out).length, 1);
  for (let i = 0; i < 3; i++) runBackup({ db, outDir: out, passphrase: 'pw', keep: 2 });
  assert.equal(readdirSync(out).length, 2);
});
