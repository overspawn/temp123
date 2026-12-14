import { config } from './config.js';
import { creditDeposit, recordSmallDeposit, minDepositWei } from './ledger.js';

// Minimal JSON-RPC client. Swap `rpc` in tests.
export function makeRpc(url) {
  let id = 0;
  return async (method, params = []) => {
    const r = await fetch(url, {
      method: 'POST',
      headers: { 'content-type': 'application/json' },
      body: JSON.stringify({ jsonrpc: '2.0', id: ++id, method, params }),
    });
    const j = await r.json();
    if (j.error) throw new Error(`${method}: ${j.error.message}`);
    return j.result;
  };
}

const hex = (n) => '0x' + n.toString(16);

// Every ETH transfer into `address` between two blocks, including *internal* transfers
// (ETH sent by a contract, e.g. Coinbase and other exchange batch withdrawals).
// Uses Alchemy's alchemy_getAssetTransfers, so RPC_URL must be an Alchemy URL.
async function transfersTo(rpc, address, fromBlock, toBlock) {
  const out = [];
  let pageKey;
  do {
    const r = await rpc('alchemy_getAssetTransfers', [{
      fromBlock: hex(fromBlock), toBlock: hex(toBlock), toAddress: address,
      category: ['external', 'internal'], excludeZeroValue: true, maxCount: '0x3e8',
      ...(pageKey ? { pageKey } : {}),
    }]);
    out.push(...r.transfers);
    pageKey = r.pageKey;
  } while (pageKey);
  return out;
}

// For each deposit address: read its balance at the confirmed block (cheap). Only when it
// changed, fetch the transfers since that address's cursor and credit each one once.
// Sweeps also change the balance; that just triggers a lookup that finds nothing new.
// getPrice() returns the ETH/USD price (x1e8, BigInt) or throws. It is only asked for when there is
// something to credit; if it fails, the scan stops before that address's cursor moves, so the
// deposit is simply retried on the next scan instead of being credited at a wrong price.
export async function scan(db, rpc, getPrice) {
  let price = null;
  const priceNow = async () => (price ??= await getPrice());
  const head = parseInt(await rpc('eth_blockNumber'), 16);
  const safe = head - config.confirmations;
  const users = db.prepare('SELECT id, deposit_address, deposit_cursor, last_balance FROM users WHERE deposit_address IS NOT NULL').all();
  let credited = 0, checked = 0;
  for (const u of users) {
    const balance = BigInt(await rpc('eth_getBalance', [u.deposit_address, hex(safe)])).toString();
    if (u.deposit_cursor != null && u.deposit_cursor >= safe) continue;
    if (u.deposit_cursor != null && balance === u.last_balance) continue;
    const from = u.deposit_cursor != null ? u.deposit_cursor + 1
      : config.watcherStartBlock ?? Math.max(0, safe - config.lookbackBlocks);
    checked++;
    const receipts = new Map();
    for (const t of await transfersTo(rpc, u.deposit_address, from, safe)) {
      if (t.asset && t.asset !== 'ETH') continue;
      const wei = BigInt(t.rawContract?.value ?? '0x0');
      if (wei < config.dustWei) continue;
      if (!receipts.has(t.hash)) receipts.set(t.hash, await rpc('eth_getTransactionReceipt', [t.hash]));
      if (receipts.get(t.hash)?.status !== '0x1') continue;
      const key = t.uniqueId ?? `${t.hash}:${t.category}`;
      // Below the minimum: held until the player's small transfers add up to it.
      const p = await priceNow();
      if (wei < minDepositWei(p)) { if (recordSmallDeposit(db, u.id, key, wei, p)) credited++; continue; }
      if (creditDeposit(db, u.id, key, wei, p, t.hash)) credited++;
    }
    db.prepare('UPDATE users SET deposit_cursor = ?, last_balance = ? WHERE id = ?').run(safe, balance, u.id);
  }
  return { checked, credited };
}

export function startWatcher(db, rpc, getPrice, intervalMs = 20_000) {
  const tick = () => scan(db, rpc, getPrice)
    .then((r) => { if (r.credited) console.log(`watcher: credited ${r.credited} deposit(s)`); })
    .catch((e) => console.error('watcher:', e.message));
  tick();
  return setInterval(tick, intervalMs);
}
