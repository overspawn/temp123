import { test } from 'node:test';
import assert from 'node:assert/strict';
import { HDNodeWallet, Mnemonic } from 'ethers';
import { planSweep, signerFor } from '../src/sweep.js';

const PHRASE = 'test test test test test test test test test test test junk';
const gwei = 10n ** 9n;

test('plan leaves each address at zero and skips dust and empty addresses', () => {
  const maxFeePerGas = 30n * gwei;                 // fee = 21000 * 30 gwei = 0.00063 ETH
  const fee = 21_000n * maxFeePerGas;
  const { moves, skipped } = planSweep([
    { index: 1, address: '0xa', balance: 10n ** 16n },   // 0.01 ETH -> sweep
    { index: 2, address: '0xb', balance: 0n },           // empty -> ignored
    { index: 3, address: '0xc', balance: fee + 5n },     // barely above fee -> skip
    { index: 4, address: '0xd', balance: fee * 2n },     // net == fee -> skip
  ], { maxFeePerGas });
  assert.equal(moves.length, 1);
  assert.equal(moves[0].value + moves[0].fee, 10n ** 16n);
  assert.deepEqual(skipped.map((s) => s.index), [3, 4]);
});

test('signer matches the derived address and refuses a wrong seed', () => {
  const root = HDNodeWallet.fromMnemonic(Mnemonic.fromPhrase(PHRASE), "m/44'/60'/0'");
  const expected = root.deriveChild(0).deriveChild(7).address;
  assert.equal(signerFor(PHRASE.toUpperCase() + ' ', 7, expected).address, expected);
  const other = 'legal winner thank year wave sausage worth useful legal winner thank yellow';
  assert.throws(() => signerFor(other, 7, expected), /wrong seed/);
});
