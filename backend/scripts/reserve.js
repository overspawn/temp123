// House reserve, for the owners. Run as root on the server.
//   node --experimental-sqlite scripts/reserve.js show
//   node --experimental-sqlite scripts/reserve.js adjust <coins> "<note>" [key]
// show: total reserve, what players are owed, open-bet exposure, available capital, and a bookkeeping check.
// adjust: add house capital (negative to take it out). Recorded once per key; the default key is the date
// and the note, so running the same command twice the same day does nothing the second time.
// The starting reserve is RESERVE_START in /etc/blockbet/backend.env, recorded the first time the backend starts.
import { openDb } from '../src/db.js';
import { config } from '../src/config.js';
import { existsSync } from 'node:fs';
if (!existsSync(config.dbPath)) { console.error(`No database at ${config.dbPath}: check DB_PATH in /etc/blockbet/backend.env.`); process.exit(1); }
import { reserveState, adjustReserve, reconcile } from '../src/reserve.js';
import { tx } from '../src/ledger.js';

const [cmd, amount, note, key] = process.argv.slice(2);
const db = openDb(config.dbPath);
const c = (u) => (u / config.unitsPerCoin).toLocaleString('en-US', { minimumFractionDigits: 2, maximumFractionDigits: 2 });
const show = (s) => {
  for (const [k, v] of Object.entries(s)) console.log(`  ${k.padEnd(14)} ${c(v).padStart(16)}`);
  const bad = reconcile(db);
  console.log(bad.length ? 'BOOKS DO NOT BALANCE:\n  - ' + bad.join('\n  - ') : 'Books balance.');
};
if (cmd === 'show') show(reserveState(db));
else if (cmd === 'adjust') {
  const units = Math.round(Number(amount) * config.unitsPerCoin);
  const k = key || `adjust:${new Date().toISOString().slice(0, 10)}:${String(note ?? '').trim()}`;
  try { show(tx(db, () => adjustReserve(db, units, note, k))); console.log(`Recorded ${c(units)} coins (key ${k}).`); }
  catch (e) { console.error(e.message); process.exit(1); }
} else { console.error('Usage: scripts/reserve.js show | adjust <coins> "<note>" [key]'); process.exit(1); }
