import { test } from 'node:test';
import assert from 'node:assert/strict';
import { HDNodeWallet, Mnemonic } from 'ethers';
import { openDb } from '../src/db.js';
import { config } from '../src/config.js';
import { getOrCreateUser, attest, getDepositAddress, lockAccount } from '../src/ledger.js';
import { deriveAddress } from '../src/hd.js';
import { scan } from '../src/watcher.js';

// Test-only mnemonic. Never use for real funds.
const root = HDNodeWallet.fromMnemonic(Mnemonic.fromPhrase('test test test test test test test test test test test junk'), "m/44'/60'/0'");
const xpub = root.neuter().extendedKey;
config.depositXpub = xpub;
config.confirmations = 2;

test('derived addresses are deterministic, unique and match the private-key side', () => {
  const a1 = deriveAddress(xpub, 1);
  assert.equal(a1, deriveAddress(xpub, 1));
  assert.notEqual(a1, deriveAddress(xpub, 2));
  assert.equal(a1, root.deriveChild(0).deriveChild(1).address.toLowerCase());
});

test('/deposit address requires attestation and is refused when locked', () => {
  const db = openDb();
  const u = getOrCreateUser(db, 'd1');
  assert.throws(() => getDepositAddress(db, u), /18\+/);
  attest(db, u.id, config.termsVersion);
  const addr = getDepositAddress(db, db.prepare('SELECT * FROM users WHERE id=?').get(u.id));
  assert.equal(addr, deriveAddress(xpub, u.id));
  lockAccount(db, u.id, 'self_exclude');
  assert.throws(() => getDepositAddress(db, db.prepare('SELECT * FROM users WHERE id=?').get(u.id)), /locked/);
});

function fakeChain(blocks, receipts = {}) {
  return async (method, params) => {
    if (method === 'eth_blockNumber') return '0x' + (blocks.length - 1).toString(16);
    if (method === 'eth_getBlockByNumber') return blocks[parseInt(params[0], 16)];
    if (method === 'eth_getTransactionReceipt') return receipts[params[0]] ?? { status: '0x1' };
    throw new Error(method);
  };
}

test('watcher credits confirmed deposits once, skips dust, failures and other addresses', async () => {
  const db = openDb();
  const u = getOrCreateUser(db, 'd2');
  attest(db, u.id, config.termsVersion);
  const addr = getDepositAddress(db, db.prepare('SELECT * FROM users WHERE id=?').get(u.id));
  const eth = (x) => '0x' + BigInt(Math.round(x * 1e6) * 1e12).toString(16);
  const blocks = Array.from({ length: 12 }, () => ({ transactions: [] }));
  blocks[5].transactions.push({ hash: '0xgood', to: addr.toUpperCase().replace('0X', '0x'), value: eth(0.01) });
  blocks[6].transactions.push({ hash: '0xdust', to: addr, value: '0x1' });
  blocks[7].transactions.push({ hash: '0xfail', to: addr, value: eth(0.01) });
  blocks[8].transactions.push({ hash: '0xother', to: '0x000000000000000000000000000000000000dead', value: eth(1) });
  blocks[11].transactions.push({ hash: '0xunconfirmed', to: addr, value: eth(0.01) });
  const rpc = fakeChain(blocks, { '0xfail': { status: '0x0' } });

  // First call initialises the cursor just behind the safe head; rewind to scan the test blocks.
  await scan(db, rpc);
  db.prepare('UPDATE watcher_state SET last_block = 0 WHERE id = 1').run();
  const r = await scan(db, rpc, { batch: 100 });
  assert.equal(r.credited, 1);
  assert.equal(db.prepare('SELECT balance FROM users WHERE id=?').get(u.id).balance, 10_000);

  // Re-scanning the same blocks must not double-credit.
  db.prepare('UPDATE watcher_state SET last_block = 0 WHERE id = 1').run();
  assert.equal((await scan(db, rpc, { batch: 100 })).credited, 0);
  assert.equal(db.prepare('SELECT balance FROM users WHERE id=?').get(u.id).balance, 10_000);
  assert.equal(db.prepare('SELECT 1 FROM deposits WHERE tx_hash=?').get('0xunconfirmed'), undefined);
});
