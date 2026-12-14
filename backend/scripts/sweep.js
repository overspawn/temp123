// Moves ETH from player deposit addresses to your safe wallet.
//   node --experimental-sqlite scripts/sweep.js            -> DRY RUN (shows the plan, sends nothing)
//   node --experimental-sqlite scripts/sweep.js --send     -> asks for your seed phrase and sends
// Env: RPC_URL, SAFE_ADDRESS, DB_PATH (default blockbet.db)
import readline from 'node:readline';
import { DatabaseSync } from 'node:sqlite';
import { JsonRpcProvider, getAddress, formatEther } from 'ethers';
import { planSweep, signerFor, GAS_LIMIT } from '../src/sweep.js';

const { RPC_URL, SAFE_ADDRESS, DB_PATH = 'blockbet.db' } = process.env;
if (!RPC_URL || !SAFE_ADDRESS) { console.error('Set RPC_URL and SAFE_ADDRESS first.'); process.exit(1); }
const safe = getAddress(SAFE_ADDRESS);
const send = process.argv.includes('--send');

const provider = new JsonRpcProvider(RPC_URL);
const net = await provider.getNetwork();
if (net.chainId !== 1n) { console.error('Not Ethereum mainnet (chain id ' + net.chainId + '). Aborting.'); process.exit(1); }

const db = new DatabaseSync(DB_PATH, { readOnly: true });
const users = db.prepare('SELECT id, deposit_address FROM users WHERE deposit_address IS NOT NULL').all();
const entries = [];
for (const u of users) entries.push({ index: u.id, address: u.deposit_address, balance: await provider.getBalance(u.deposit_address) });

const fd = await provider.getFeeData();
if (!fd.maxFeePerGas) { console.error('Could not read gas prices. Try again.'); process.exit(1); }
const maxFeePerGas = fd.maxFeePerGas, maxPriorityFeePerGas = fd.maxPriorityFeePerGas ?? 1_000_000_000n;
const { moves, skipped, fee } = planSweep(entries, { maxFeePerGas, gasLimit: GAS_LIMIT });

console.log(`\nSafe wallet: ${safe}`);
console.log(`Checked ${users.length} deposit address(es). Gas budget per sweep: ${formatEther(fee)} ETH\n`);
for (const m of moves) console.log(`  #${m.index} ${m.address}  has ${formatEther(m.balance)}  -> sends ${formatEther(m.value)}`);
for (const s of skipped) console.log(`  #${s.index} ${s.address}  has ${formatEther(s.balance)}  SKIP (${s.reason})`);
const total = moves.reduce((a, m) => a + m.value, 0n);
console.log(`\nTotal to move: ${formatEther(total)} ETH from ${moves.length} address(es).`);
if (!moves.length) process.exit(0);
if (!send) { console.log('\nDRY RUN only. Nothing was sent. Re-run with --send to sweep.'); process.exit(0); }

function ask(q, hidden) {
  return new Promise((res) => {
    const rl = readline.createInterface({ input: process.stdin, output: process.stdout, terminal: true });
    if (hidden) rl._writeToOutput = (s) => { if (s.includes(q)) rl.output.write(s); };
    rl.question(q, (a) => { rl.close(); if (hidden) console.log(); res(a); });
  });
}
if ((await ask(`\nType the last 6 characters of your safe wallet address (${safe.slice(-6)}) to confirm: `)).trim().toLowerCase() !== safe.slice(-6).toLowerCase())
  { console.error('Did not match. Aborting.'); process.exit(1); }
const phrase = await ask('Enter the 12-word deposit seed phrase (hidden): ', true);

// Verify the seed against EVERY address before sending anything.
const signers = moves.map((m) => signerFor(phrase, m.index, m.address));
for (let i = 0; i < moves.length; i++) {
  const w = signers[i].connect(provider);
  const tx = await w.sendTransaction({ to: safe, value: moves[i].value, gasLimit: GAS_LIMIT, maxFeePerGas, maxPriorityFeePerGas, type: 2 });
  console.log(`#${moves[i].index}: sent ${formatEther(moves[i].value)} ETH  tx ${tx.hash}`);
}
console.log('\nDone. Wait a minute or two, then check your safe wallet.');
