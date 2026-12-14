// One-off backup (also usable from cron): node --experimental-sqlite scripts/backup.js
// Reads the same BACKUP_* settings as the server (and .env).
import { config } from '../src/config.js';
import { openDb } from '../src/db.js';
import { runBackup } from '../src/backup.js';

if (!config.backup.passphrase) { console.error('Set BACKUP_PASSPHRASE first.'); process.exit(1); }
console.log(runBackup({ db: openDb(config.dbPath), ...config.backup }));
