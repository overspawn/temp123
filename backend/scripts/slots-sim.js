// Measure the tumble slot's return by simulation (no database):
//   node scripts/slots-sim.js [spins=1000000] [buys=50000]
import { playRound, BUY_COST } from '../src/games/tumble.js';
const N = Number(process.argv[2] || 1_000_000), B = Number(process.argv[3] || 50_000);
let tot = 0, trig = 0, hits = 0;
for (let i = 0; i < N; i++) { const r = playRound(Math.random, false); tot += r.total; if (r.freeSpins) trig++; if (r.total > 0) hits++; }
let btot = 0;
for (let i = 0; i < B; i++) btot += playRound(Math.random, true).total;
console.log(`base game: return ${(tot / N).toFixed(2)}%, wins on ${(100 * hits / N).toFixed(1)}% of spins, bonus 1 in ${Math.round(N / trig)}`);
console.log(`bonus buy (${BUY_COST}x): return ${(btot / B / BUY_COST).toFixed(2)}%`);
