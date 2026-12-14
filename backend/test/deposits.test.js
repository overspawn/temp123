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
const PRICE = 10_000n * 10n ** 8n; // $10,000 per ETH
config.minDepositUsd = 50; // = 0.005 ETH at this price
const getPrice = async () => PRICE;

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

// Fake Alchemy node: a list of transfers (with block numbers) and balances derived from them.
function fakeAlchemy(chain) {
  const { transfers, receipts = {} } = chain;
  const calls = { transfers: 0 };
  const rpc = async (method, params) => {
    if (method === 'eth_blockNumber') return '0x' + chain.head.toString(16);
    if (method === 'eth_getBalance') {
      const [addr, tag] = params; const at = parseInt(tag, 16);
      return '0x' + transfers.filter((t) => t.to === addr && t.block <= at)
        .reduce((a, t) => a + BigInt(t.rawContract.value), 0n).toString(16);
    }
    if (method === 'alchemy_getAssetTransfers') {
      calls.transfers++;
      const { fromBlock, toBlock, toAddress } = params[0];
      const lo = parseInt(fromBlock, 16), hi = parseInt(toBlock, 16);
      return { transfers: transfers.filter((t) => t.to === toAddress && t.block >= lo && t.block <= hi) };
    }
    if (method === 'eth_getTransactionReceipt') return receipts[params[0]] ?? { status: '0x1' };
    throw new Error(method);
  };
  return { rpc, calls };
}

test('watcher credits external AND internal (exchange) transfers once, skips dust, failures and unconfirmed', async () => {
  const db = openDb();
  const u = getOrCreateUser(db, 'd2');
  attest(db, u.id, config.termsVersion);
  const addr = getDepositAddress(db, db.prepare('SELECT * FROM users WHERE id=?').get(u.id));
  const eth = (x) => '0x' + (BigInt(Math.round(x * 1e6)) * 10n ** 12n).toString(16);
  const T = (hash, block, value, category = 'external', uniqueId = `${hash}:${category}`) =>
    ({ hash, block, to: addr, asset: 'ETH', category, uniqueId, rawContract: { value } });
  const chain = {
    head: 100,
    transfers: [
      T('0xgood', 50, eth(0.01)),
      T('0xcoinbase', 60, eth(0.001), 'internal', '0xcoinbase:internal:0'),   // like the real Coinbase deposit
      T('0xbatch', 61, eth(0.002), 'internal', '0xbatch:internal:0'),
      T('0xbatch', 61, eth(0.003), 'internal', '0xbatch:internal:1'),          // two transfers, one tx
      T('0xdust', 62, '0x1'),
      T('0xfail', 63, eth(0.01)),
      T('0xunconfirmed', 99, eth(0.01)),
    ],
    receipts: { '0xfail': { status: '0x0' } },
  };
  const { rpc, calls } = fakeAlchemy(chain);
  config.confirmations = 2;
  // 0.01 ETH is credited directly. 0.001 + 0.002 + 0.003 are each below the 0.005 minimum,
  // so they are held and credited together (one batch) once their total reaches it.
  const r = await scan(db, rpc, getPrice);
  assert.equal(r.credited, 2);
  const bal = () => db.prepare('SELECT balance FROM users WHERE id=?').get(u.id).balance;
  assert.equal(bal(), 10_000 + 1_000 + 2_000 + 3_000);

  // Nothing changed: no transfer lookup, no double credit.
  const before = calls.transfers;
  assert.equal((await scan(db, rpc, getPrice)).credited, 0);
  assert.equal(calls.transfers, before);

  // Head moves so the previously unconfirmed deposit is now confirmed: credited exactly once.
  chain.head = 110;
  assert.equal((await scan(db, rpc, getPrice)).credited, 1);
  assert.equal(bal(), 26_000);

  // Forcing a full rescan (cursor wiped) must not double-credit anything.
  db.prepare('UPDATE users SET deposit_cursor = NULL, last_balance = NULL WHERE id=?').run(u.id);
  assert.equal((await scan(db, rpc, getPrice)).credited, 0);
  assert.equal(bal(), 26_000);
});

test('deposits recorded by the old watcher (bare tx hash) are not re-credited', async () => {
  const db = openDb();
  const u = getOrCreateUser(db, 'd3');
  attest(db, u.id, config.termsVersion);
  const addr = getDepositAddress(db, db.prepare('SELECT * FROM users WHERE id=?').get(u.id));
  const { creditDeposit } = await import('../src/ledger.js');
  creditDeposit(db, u.id, '0xold', 10n ** 16n, PRICE);
  const { rpc } = fakeAlchemy({ head: 100, transfers: [
    { hash: '0xold', block: 10, to: addr, asset: 'ETH', category: 'external', uniqueId: '0xold:external', rawContract: { value: '0x' + (10n ** 16n).toString(16) } },
  ] });
  assert.equal((await scan(db, rpc, getPrice)).credited, 0);
  assert.equal(db.prepare('SELECT balance FROM users WHERE id=?').get(u.id).balance, 10_000);
});

test('old databases get the new watcher columns', () => {
  const db = openDb();
  const cols = db.prepare('PRAGMA table_info(users)').all().map((c) => c.name);
  assert.ok(cols.includes('deposit_cursor') && cols.includes('last_balance'));
});
