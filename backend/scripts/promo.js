// Give promo coins (not paid for with ETH) to players. Run as root on the server; works on the live server.
//   node --experimental-sqlite scripts/promo.js 500 "advertisement: tiktok video" SomePlayer [OtherPlayer...]
// Coins are whole coins (500 = 500.00). Promo coins are only playable against the house, winnings from
// them stay promo, and they can never be tipped or used in coinflip/jackpot. Every grant is recorded
// (promo_grants table, ledger ref PROMO:<reason>) and shown in /bbadmin.
import { openDb } from '../src/db.js';
import { config } from '../src/config.js';
import { grantPromo } from '../src/promo.js';

const [amount, reason, ...names] = process.argv.slice(2);
const coins = Number(amount);
if (!names.length || !(coins > 0) || !reason) { console.error('Usage: scripts/promo.js <coins> "<reason>" <name> [name...]'); process.exit(1); }
const units = Math.round(coins * config.unitsPerCoin);
const db = openDb(config.dbPath);
for (const n of names) {
  const r = await fetch('https://api.mojang.com/users/profiles/minecraft/' + encodeURIComponent(n));
  if (!r.ok) { console.error(`  ${n}: no such Minecraft account (skipped)`); continue; }
  const { id, name } = await r.json();
  const uuid = `${id.slice(0, 8)}-${id.slice(8, 12)}-${id.slice(12, 16)}-${id.slice(16, 20)}-${id.slice(20)}`;
  try {
    const b = grantPromo(db, config, uuid, name, units, reason);
    console.log(`  ${name}: +${(units / config.unitsPerCoin).toFixed(2)} promo coins (${reason}); balance ${(b.balance / config.unitsPerCoin).toFixed(2)}, of which promo ${(b.promo_balance / config.unitsPerCoin).toFixed(2)}`);
  } catch (e) { console.error(`  ${name}: ${e.message}`); }
}
