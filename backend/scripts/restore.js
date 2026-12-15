// Restore: node scripts/restore.js <backup.tar.gz.enc> <empty-dest-dir>
// Passphrase comes from BACKUP_PASSPHRASE. Puts blockbet.db and .env (and any extra folders) in the dest dir.
import { restoreBackup } from '../src/backup.js';

const [file, dest] = process.argv.slice(2);
if (!file || !dest || !process.env.BACKUP_PASSPHRASE) {
  console.error('Usage: BACKUP_PASSPHRASE=... node scripts/restore.js <backup.tar.gz.enc> <dest-dir>');
  process.exit(1);
}
restoreBackup(file, process.env.BACKUP_PASSPHRASE, dest);
console.log(`Restored into ${dest}. Copy blockbet.db and .env where the server expects them, then start it.`);
