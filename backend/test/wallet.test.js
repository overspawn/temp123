import { test } from 'node:test';
import assert from 'node:assert/strict';
import { HDNodeWallet, Mnemonic } from 'ethers';
import { deriveAddress } from '../src/hd.js';
import { signerFor } from '../src/sweep.js';

// scripts/wallet.js prints the xpub at m/44'/60'/0'. The server derives deposit addresses from it and the
// sweep tool re-derives the same keys from the seed. All three must agree or deposits become unsweepable.
test('wallet xpub, server deposit addresses and sweep keys agree', () => {
  const phrase = 'test test test test test test test test test test test junk';
  const xpub = HDNodeWallet.fromMnemonic(Mnemonic.fromPhrase(phrase), "m/44'/60'/0'").neuter().extendedKey;
  assert.match(xpub, /^xpub/);
  assert.equal(deriveAddress(xpub, 1), '0x70997970c51812dc3a010c7d01b50e0d17dc79c8');
  for (const i of [1, 2, 50]) assert.equal(signerFor(phrase, i, deriveAddress(xpub, i)).address.toLowerCase(), deriveAddress(xpub, i));
});
