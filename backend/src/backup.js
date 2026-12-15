// Consistent, encrypted, off-box backups.
//
// A backup is one file: tar.gz of { db snapshot, .env, optional extra paths }, encrypted with a
// passphrase (AES-256-GCM, scrypt key). It holds every player's fair-play seeds and the whole
// ledger, so it is never written unencrypted outside a temp dir that is deleted afterwards.
// The encrypted file is then handed to BACKUP_UPLOAD_CMD (e.g. rclone/aws/scp) to leave the box.
import { execFileSync, spawnSync } from 'node:child_process';
import { createCipheriv, createDecipheriv, randomBytes, scryptSync } from 'node:crypto';
import { copyFileSync, existsSync, mkdirSync, mkdtempSync, readFileSync, readdirSync, rmSync, statSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { basename, join, resolve } from 'node:path';

const MAGIC = Buffer.from('BBBK1');

// VACUUM INTO writes a transactionally consistent copy even while the server is writing (WAL).
export function snapshotDb(db, destPath) {
  db.exec(`VACUUM INTO '${destPath.replaceAll("'", "''")}'`);
}

export function encrypt(plain, passphrase) {
  if (!passphrase) throw new Error('BACKUP_PASSPHRASE is required');
  const salt = randomBytes(16), iv = randomBytes(12);
  const key = scryptSync(passphrase, salt, 32);
  const c = createCipheriv('aes-256-gcm', key, iv);
  const body = Buffer.concat([c.update(plain), c.final()]);
  return Buffer.concat([MAGIC, salt, iv, c.getAuthTag(), body]);
}

export function decrypt(blob, passphrase) {
  if (!blob.subarray(0, MAGIC.length).equals(MAGIC)) throw new Error('not a BlockBet backup');
  let o = MAGIC.length;
  const salt = blob.subarray(o, o += 16), iv = blob.subarray(o, o += 12), tag = blob.subarray(o, o += 16);
  const d = createDecipheriv('aes-256-gcm', scryptSync(passphrase, salt, 32), iv);
  d.setAuthTag(tag);
  try { return Buffer.concat([d.update(blob.subarray(o)), d.final()]); }
  catch { throw new Error('wrong passphrase or corrupted backup'); }
}

const stamp = () => new Date().toISOString().replace(/[:.]/g, '-');

export function pruneLocal(dir, keep) {
  const files = readdirSync(dir).filter((f) => /^blockbet-.*\.tar\.gz\.enc$/.test(f)).sort();
  for (const f of files.slice(0, Math.max(0, files.length - keep))) rmSync(join(dir, f));
}

// opts: { db, outDir, passphrase, envPath?, extraPaths?, uploadCmd?, keep? }
export function runBackup({ db, outDir, passphrase, envPath, extraPaths = [], uploadCmd, keep = 48 }) {
  mkdirSync(outDir, { recursive: true });
  const work = mkdtempSync(join(tmpdir(), 'blockbet-bk-'));
  try {
    const stage = join(work, 'stage');
    mkdirSync(stage);
    snapshotDb(db, join(stage, 'blockbet.db'));
    if (envPath && existsSync(envPath)) copyFileSync(envPath, join(stage, '.env'));
    const entries = ['blockbet.db', ...(existsSync(join(stage, '.env')) ? ['.env'] : [])];
    const tarArgs = ['-czf', join(work, 'b.tar.gz'), '-C', stage, ...entries];
    for (const p of extraPaths) {
      if (!existsSync(p)) throw new Error(`BACKUP_EXTRA_PATHS: ${p} does not exist`);
      const abs = resolve(p);
      tarArgs.push('-C', join(abs, '..'), basename(abs));
    }
    execFileSync('tar', tarArgs);
    const out = join(outDir, `blockbet-${stamp()}.tar.gz.enc`);
    writeFileSync(out, encrypt(readFileSync(join(work, 'b.tar.gz')), passphrase), { mode: 0o600 });
    if (uploadCmd) {
      const r = spawnSync('sh', ['-c', uploadCmd], { env: { ...process.env, BACKUP_FILE: out }, stdio: 'inherit' });
      if (r.status !== 0) throw new Error(`upload command failed (exit ${r.status}); local copy kept at ${out}`);
    }
    pruneLocal(outDir, keep);
    return { file: out, bytes: statSync(out).size, uploaded: !!uploadCmd };
  } finally {
    rmSync(work, { recursive: true, force: true });
  }
}

export function restoreBackup(file, passphrase, destDir) {
  mkdirSync(destDir, { recursive: true });
  const tar = join(mkdtempSync(join(tmpdir(), 'blockbet-rs-')), 'b.tar.gz');
  try {
    writeFileSync(tar, decrypt(readFileSync(file), passphrase));
    execFileSync('tar', ['-xzf', tar, '-C', destDir]);
  } finally {
    rmSync(join(tar, '..'), { recursive: true, force: true });
  }
}

// Plain local snapshot (no encryption, never leaves the box). Used when no passphrase is set.
export function backupNow(db, dir, keep) {
  mkdirSync(dir, { recursive: true });
  const file = join(dir, `blockbet-${stamp()}.db`);
  snapshotDb(db, file);
  const old = readdirSync(dir).filter((f) => /^blockbet-.*\.db$/.test(f)).sort();
  for (const f of old.slice(0, Math.max(0, old.length - keep))) rmSync(join(dir, f));
  return file;
}

// Runs a backup now and then every `everyMin` minutes. Never throws: a failed backup is logged loudly.
// With a passphrase: encrypted bundle, uploaded by uploadCmd. Without: plain local db snapshot + a warning.
export function startBackups(db, cfg, log = console) {
  if (!cfg.passphrase) log.warn('BACKUP_PASSPHRASE not set: only plain local snapshots, nothing leaves this machine (see docs/BACKUPS.md)');
  const once = () => {
    try {
      if (!cfg.passphrase) { log.log(`backup ok (local, unencrypted): ${backupNow(db, cfg.outDir, cfg.keep)}`); return; }
      const r = runBackup({ db, ...cfg });
      log.log(`backup ok: ${r.file} (${r.bytes} bytes${r.uploaded ? ', uploaded' : ', NOT uploaded: no BACKUP_UPLOAD_CMD'})`);
    } catch (e) {
      log.error(`BACKUP FAILED: ${e.message}`);
    }
  };
  once();
  return setInterval(once, cfg.everyMin * 60_000).unref();
}
