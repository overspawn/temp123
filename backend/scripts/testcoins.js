// Give free coins to players on a TEST server. Refuses unless TEST_SERVER=1.
//   node --experimental-sqlite scripts/testcoins.js 10000 Skilled detth
// Coins are whole coins (10000 = 10,000.00). Names are looked up with Mojang. Stop the backend first.
import { openDb } from '../src/db.js';
import { config } from '../src/config.js';
import { grantTestCoins } from '../src/testcoins.js';

const [amount, ...names] = process.argv.slice(2);
const coins = Number(amount);
if (!names.length || !(coins > 0)) { console.error('Usage: scripts/testcoins.js <coins> <name> [name...]'); process.exit(1); }
if (!config.testServer) { console.error('Refused: TEST_SERVER is not 1. Test coins are only for a test server.'); process.exit(1); }
const units = Math.round(coins * config.unitsPerCoin);

const db = openDb(config.dbPath);
for (const n of names) {
  const r = await fetch('https://api.mojang.com/users/profiles/minecraft/' + encodeURIComponent(n));
  if (!r.ok) { console.error(`  ${n}: no such Minecraft account (skipped)`); continue; }
  const { id, name } = await r.json();
  const uuid = `${id.slice(0, 8)}-${id.slice(8, 12)}-${id.slice(12, 16)}-${id.slice(16, 20)}-${id.slice(20)}`;
  const bal = grantTestCoins(db, config, uuid, name, units);
  console.log(`  ${name}: +${(units / config.unitsPerCoin).toFixed(2)} test coins, balance now ${(bal / config.unitsPerCoin).toFixed(2)}`);
}
