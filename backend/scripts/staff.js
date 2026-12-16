// Staff accounts: reset every staff account (the plugin config's admins, plus STAFF_UUIDS) to its staff coins. Run as root on the server:
//   node --experimental-sqlite scripts/staff.js reset
//   node --experimental-sqlite scripts/staff.js list
// Safe while the backend runs. Staff coins never count toward the reserve (see src/staff.js).
import { openDb } from '../src/db.js';
import { config } from '../src/config.js';
import { existsSync } from 'node:fs';
if (!existsSync(config.dbPath)) { console.error(`No database at ${config.dbPath}: check DB_PATH in /etc/blockbet/backend.env.`); process.exit(1); }
import { resetStaff } from '../src/staff.js';
import { staffUuids } from '../src/staffList.js';
import { reserveState } from '../src/reserve.js';

const cmd = process.argv[2];
if (!staffUuids().size) { console.error(`No staff: no admins in ${config.staffConfigFile} and no STAFF_UUIDS in /etc/blockbet/backend.env.`); process.exit(1); }
const db = openDb(config.dbPath);
db.exec('PRAGMA busy_timeout = 5000');
const c = (u) => (u / config.unitsPerCoin).toLocaleString('en-US', { minimumFractionDigits: 2, maximumFractionDigits: 2 });
if (cmd === 'list') {
  for (const uuid of staffUuids()) {
    const u = db.prepare('SELECT * FROM users WHERE mc_uuid = ?').get(uuid);
    console.log(`  ${uuid}  ${u ? `${u.name ?? '(not joined yet)'}  ${c(u.balance)} coins (paid ${c(u.balance - u.promo_balance)})` : 'not joined yet'}`);
  }
} else if (cmd === 'reset') {
  for (const r of resetStaff(db, config))
    console.log(r.error ? `  ${r.uuid}: NOT reset: ${r.error}` : `  ${r.name ?? r.uuid}: ${c(r.balance)} staff coins` + (r.paidRemoved ? ` (removed ${c(r.paidRemoved)} paid coins)` : ''));
  const s = reserveState(db);
  console.log(`Reserve now: total ${c(s.total)}, owed to players ${c(s.liabilities)}, available ${c(s.available)}`);
} else { console.error('Usage: scripts/staff.js reset | list'); process.exit(1); }
