// How every game is really doing: bets, amount wagered, paid back, return to players and house profit,
// split into paid coins (real money) and promo/staff coins (no value). Run as root on the server:
//   node --experimental-sqlite scripts/games.js          all time
//   node --experimental-sqlite scripts/games.js 7        last 7 days
// Read-only. A game's return should settle near its listed odds (about 96%) as bets pile up; a few big
// wins move it a lot while there are only hundreds of bets.
import { openDb } from '../src/db.js';
import { config } from '../src/config.js';
import { existsSync } from 'node:fs';
if (!existsSync(config.dbPath)) { console.error(`No database at ${config.dbPath}: check DB_PATH in /etc/blockbet/backend.env.`); process.exit(1); }
const days = Number(process.argv[2] || 0);
const db = openDb(config.dbPath);
db.exec('PRAGMA busy_timeout = 5000');
const c = (u) => (u / config.unitsPerCoin).toLocaleString('en-US', { minimumFractionDigits: 2, maximumFractionDigits: 2 });
const where = days > 0 ? `WHERE created_at >= datetime('now', '-${Math.floor(days)} days')` : '';
const rows = db.prepare(`SELECT game, COUNT(*) n, SUM(wager) w, SUM(payout) p, SUM(promo) pw,
  SUM(CASE WHEN wager > 0 THEN payout * promo / wager ELSE 0 END) pp FROM bets ${where} GROUP BY game ORDER BY w DESC`).all();
console.log(days ? `Last ${days} days` : 'All time');
console.log('game        bets   wagered        paid back      return   house profit (paid coins only)');
for (const r of rows) {
  const paidW = r.w - r.pw, paidP = r.p - Math.floor(r.pp);
  console.log(`${r.game.padEnd(10)} ${String(r.n).padStart(6)}  ${c(r.w).padStart(13)}  ${c(r.p).padStart(13)}  ${(100 * r.p / Math.max(1, r.w)).toFixed(1).padStart(6)}%   ${c(paidW - paidP).padStart(12)}`);
}
const top = db.prepare(`SELECT u.id, u.name, b.game, SUM(b.payout - b.wager) net, COUNT(*) n FROM bets b JOIN users u ON u.id = b.user_id ${where.replace('created_at', 'b.created_at')}
  GROUP BY b.user_id, b.game ORDER BY net DESC LIMIT 5`).all();
console.log('\nBiggest winners (all coins):');
for (const t of top) console.log(`  #${String(t.id).padEnd(5)} ${(t.name ?? '?').padEnd(16)} ${t.game.padEnd(10)} ${t.net >= 0 ? '+' : ''}${c(t.net)} over ${t.n} bets`);
