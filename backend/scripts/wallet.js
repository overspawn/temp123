// Deposit wallet helper. Run this on YOUR OWN PC, never on the server.
//   node scripts/wallet.js new    -> makes a new 12-word deposit seed, shows it once, prints the xpub
//   node scripts/wallet.js xpub   -> asks for an existing deposit seed (hidden), prints the xpub
// The xpub is what the server needs (DEPOSIT_XPUB). The seed stays on paper with the owners.
// Uses the same path as scripts/sweep.js (m/44'/60'/0', then 0/index), so sweeping later finds the funds.
import readline from 'node:readline';
import { randomBytes } from 'node:crypto';
import { HDNodeWallet, Mnemonic } from 'ethers';
import { deriveAddress } from '../src/hd.js';

const PATH = "m/44'/60'/0'";
const mode = process.argv[2];

function ask(q, hidden) {
  return new Promise((res) => {
    const rl = readline.createInterface({ input: process.stdin, output: process.stdout, terminal: true });
    if (hidden) rl._writeToOutput = (s) => { if (s.includes(q)) rl.output.write(s); };
    rl.question(q, (a) => { rl.close(); if (hidden) console.log(); res(a); });
  });
}

function show(mnemonic) {
  const xpub = HDNodeWallet.fromMnemonic(mnemonic, PATH).neuter().extendedKey;
  console.log('\nYour xpub (this goes on the server, it is safe to paste into setup):\n');
  console.log('  ' + xpub + '\n');
  console.log('Check: player #1 deposits to ' + deriveAddress(xpub, 1));
  console.log('       player #2 deposits to ' + deriveAddress(xpub, 2));
  console.log('\nThe xpub can only make addresses. It cannot spend. The seed can: keep it on paper only.');
}

if (mode === 'new') {
  const m = Mnemonic.fromEntropy(randomBytes(16));
  console.log('\nNEW DEPOSIT SEED. Write these 12 words on paper, in order. Do not photograph, copy or type them anywhere.\n');
  m.phrase.split(' ').forEach((w, i) => console.log(`  ${String(i + 1).padStart(2)}. ${w}`));
  await ask('\nPress Enter once they are written down...');
  console.clear();
  const check = await ask('Type the 12 words back to check your paper copy (hidden): ', true);
  if (check.trim().toLowerCase().split(/\s+/).join(' ') !== m.phrase) {
    console.log('\nThat does not match. Nothing was saved. Run it again and copy the words carefully.');
    process.exit(1);
  }
  console.clear();
  show(m);
} else if (mode === 'xpub') {
  const phrase = (await ask('Enter the deposit seed phrase (hidden): ', true)).trim().toLowerCase().split(/\s+/).join(' ');
  if (!Mnemonic.isValidMnemonic(phrase)) { console.log('That is not a valid seed phrase (check spelling and word count).'); process.exit(1); }
  console.clear();
  show(Mnemonic.fromPhrase(phrase));
} else {
  console.log('Usage: node scripts/wallet.js new   |   node scripts/wallet.js xpub');
  process.exit(1);
}
