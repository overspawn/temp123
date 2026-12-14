import { mkdirSync, readdirSync, rmSync } from 'node:fs';
import { join } from 'node:path';
import { config } from './config.js';

// Consistent snapshot of the live database (VACUUM INTO is safe while the server runs).
export function backupNow(db, dir = config.backups.dir, keep = config.backups.keep) {
  mkdirSync(dir, { recursive: true });
  const stamp = new Date().toISOString().replace(/[:.]/g, '-').slice(0, 19);
  const file = join(dir, `blockbet-${stamp}.db`);
  db.exec(`VACUUM INTO '${file.replace(/'/g, "''")}'`);
  const old = readdirSync(dir).filter((f) => /^blockbet-.*\.db$/.test(f)).sort();
  for (const f of old.slice(0, Math.max(0, old.length - keep))) rmSync(join(dir, f));
  return file;
}

export function startBackups(db) {
  const run = () => { try { console.log('backup:', backupNow(db)); } catch (e) { console.error('backup failed:', e.message); } };
  run();
  return setInterval(run, config.backups.everyHours * 3600_000);
}
