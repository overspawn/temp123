import { test } from 'node:test';
import assert from 'node:assert/strict';
import { HDNodeWallet, Mnemonic, id as keccak } from 'ethers';
import { openDb } from '../src/db.js';
import { config } from '../src/config.js';
import { getOrCreateUser, attest, getDepositAddress, creditDeposit, weiToUnits, minDepositWei } from '../src/ledger.js';
import { scan } from '../src/watcher.js';
import { parseRoundData, makeChainlinkPrice, peekPrice, resetPriceCache, LATEST_ROUND_DATA } from '../src/price.js';

const root = HDNodeWallet.fromMnemonic(Mnemonic.fromPhrase('test test test test test test test test test test test junk'), "m/44'/60'/0'");
config.depositXpub = root.neuter().extendedKey;
config.confirmations = 2;

const word = (n) => BigInt(n).toString(16).padStart(64, '0');
const roundData = ({ price, updatedAt, roundId = 100, answeredInRound = roundId }) =>
  '0x' + word(roundId) + word(BigInt.asUintN(256, BigInt(price))) + word(updatedAt) + word(updatedAt) + word(answeredInRound);
const NOW = 1_800_000_000;
const usd = (x) => BigInt(Math.round(x * 1e8));

test('the Chainlink call selector is latestRoundData()', () => {
  assert.equal(LATEST_ROUND_DATA, keccak('latestRoundData()').slice(0, 10));
});

test('exactly $20 of ETH credits exactly 20.00 coins', () => {
  const p = usd(2000); // $2,000 per ETH
  assert.equal(weiToUnits(10n ** 16n, p), 2000);                 // 0.01 ETH = $20 = 20.00 coins
  assert.equal(weiToUnits(10n ** 16n, p) / config.unitsPerCoin, 20);
  const p2 = usd(2320.82);
  const wei = (20n * 10n ** 26n) / p2;                             // ETH worth just over/under $20
  const u = weiToUnits(wei, p2);
  assert.ok(u === 2000 || u === 1999, 'rounds down to the cent');
  const db = openDb(); const user = getOrCreateUser(db, 'u20');
  creditDeposit(db, user.id, 'k', 10n ** 16n, p);
  assert.equal(db.prepare('SELECT balance FROM users WHERE id=?').get(user.id).balance, 2000);
  assert.equal(db.prepare('SELECT price_e8 FROM deposits').get().price_e8, String(p)); // price kept for audit
});

test('minimum deposit is in dollars: $10 of ETH at the current price', () => {
  config.minDepositUsd = 10;
  const p = usd(2000);
  assert.equal(minDepositWei(p), 5n * 10n ** 15n);                 // 0.005 ETH
  assert.equal(weiToUnits(minDepositWei(p), p), 1000);             // = 10.00 coins
  assert.equal(minDepositWei(usd(4000)), 25n * 10n ** 14n);        // price doubles, minimum ETH halves
});

test('creditDeposit refuses to credit without a price', () => {
  const db = openDb(); const u = getOrCreateUser(db, 'np');
  assert.throws(() => creditDeposit(db, u.id, 'k', 10n ** 16n, null), /no ETH price/);
  assert.throws(() => creditDeposit(db, u.id, 'k', 10n ** 16n, 0n), /no ETH price/);
});

test('bad feed answers are rejected', () => {
  assert.equal(parseRoundData(roundData({ price: usd(2300), updatedAt: NOW - 60 }), NOW), usd(2300));
  assert.throws(() => parseRoundData(roundData({ price: usd(2300), updatedAt: NOW - 10_000 }), NOW), /last update/);
  assert.throws(() => parseRoundData(roundData({ price: -5, updatedAt: NOW }), NOW), /non-positive/);
  assert.throws(() => parseRoundData(roundData({ price: 0, updatedAt: NOW }), NOW), /non-positive/);
  assert.throws(() => parseRoundData(roundData({ price: usd(5), updatedAt: NOW }), NOW), /outside the allowed range/);
  assert.throws(() => parseRoundData(roundData({ price: usd(9e6), updatedAt: NOW }), NOW), /outside the allowed range/);
  assert.throws(() => parseRoundData(roundData({ price: usd(2300), updatedAt: NOW, roundId: 9, answeredInRound: 8 }), NOW), /stale round/);
  assert.throws(() => parseRoundData('0x', NOW), /unexpected/);
});

test('price is cached, and peekPrice only returns a fresh one', async () => {
  resetPriceCache();
  let calls = 0, t = NOW * 1000;
  const rpc = async (m, [call]) => { calls++; assert.equal(m, 'eth_call'); assert.equal(call.to, config.price.feed); return roundData({ price: usd(2300), updatedAt: Math.floor(t / 1000) }); };
  const get = makeChainlinkPrice(rpc, () => t);
  assert.equal(peekPrice(t), null);
  assert.equal(await get(), usd(2300));
  t += 30_000; await get(); assert.equal(calls, 1);                 // within the cache window
  t += 40_000; await get(); assert.equal(calls, 2);                 // refreshed
  assert.equal(peekPrice(t), usd(2300));
  assert.equal(peekPrice(t + 3 * 3600 * 1000), null);               // too old to show
});

test('feed outage: deposits wait (cursor does not move) and are credited at the next good price', async () => {
  config.minDepositUsd = 10;
  const db = openDb(); const u = getOrCreateUser(db, 'out');
  attest(db, u.id, config.termsVersion);
  const addr = getDepositAddress(db, db.prepare('SELECT * FROM users WHERE id=?').get(u.id));
  const value = '0x' + (10n ** 16n).toString(16); // 0.01 ETH
  const transfers = [{ hash: '0xa', block: 10, to: addr, asset: 'ETH', category: 'external', uniqueId: '0xa:external', rawContract: { value } }];
  const rpc = async (m, params) => {
    if (m === 'eth_blockNumber') return '0x64';
    if (m === 'eth_getBalance') return '0x' + BigInt(value).toString(16);
    if (m === 'alchemy_getAssetTransfers') return { transfers };
    if (m === 'eth_getTransactionReceipt') return { status: '0x1' };
    throw new Error(m);
  };
  const bal = () => db.prepare('SELECT balance FROM users WHERE id=?').get(u.id).balance;
  await assert.rejects(scan(db, rpc, async () => { throw new Error('price feed: last update 9999s ago'); }), /price feed/);
  assert.equal(bal(), 0);
  assert.equal(db.prepare('SELECT deposit_cursor FROM users WHERE id=?').get(u.id).deposit_cursor, null);
  assert.equal((await scan(db, rpc, async () => usd(2000))).credited, 1);
  assert.equal(bal(), 2000);                                         // 0.01 ETH at $2,000 = $20 = 20.00 coins
  assert.equal((await scan(db, rpc, async () => usd(9999))).credited, 0); // later price changes nothing
  assert.equal(bal(), 2000);
});
