import { config } from './config.js';
import { creditDeposit } from './ledger.js';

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
    if (j.error) throw new Error(j.error.message);
    return j.result;
  };
}

const hex = (n) => '0x' + n.toString(16);

// Scan finalized blocks (head - confirmations) for plain ETH transfers to known deposit
// addresses and credit them. Safe to call repeatedly; creditDeposit is idempotent.
// Limitation: only top-level transfers are seen. ETH sent from a contract (internal
// transactions) is not detected; the /deposit text tells players to use a normal wallet.
export async function scan(db, rpc, { batch = 50 } = {}) {
  const head = parseInt(await rpc('eth_blockNumber'), 16);
  const safe = head - config.confirmations;
  let state = db.prepare('SELECT last_block FROM watcher_state WHERE id = 1').get();
  if (!state) {
    db.prepare('INSERT INTO watcher_state (id,last_block) VALUES (1,?)').run(safe);
    return { scanned: 0, credited: 0 };
  }
  const to = Math.min(safe, state.last_block + batch);
  if (to <= state.last_block) return { scanned: 0, credited: 0 };

  const owners = new Map(
    db.prepare('SELECT id, deposit_address FROM users WHERE deposit_address IS NOT NULL').all()
      .map((u) => [u.deposit_address.toLowerCase(), u.id]),
  );
  let credited = 0;
  for (let b = state.last_block + 1; b <= to; b++) {
    const block = await rpc('eth_getBlockByNumber', [hex(b), true]);
    for (const t of block?.transactions ?? []) {
      const userId = t.to && owners.get(t.to.toLowerCase());
      if (!userId) continue;
      const wei = BigInt(t.value);
      if (wei < config.minDepositWei) continue;
      const receipt = await rpc('eth_getTransactionReceipt', [t.hash]);
      if (!receipt || receipt.status !== '0x1') continue;
      if (creditDeposit(db, userId, t.hash, wei)) credited++;
    }
    // Advance only after the block is fully processed, so a crash re-scans it.
    db.prepare('UPDATE watcher_state SET last_block = ? WHERE id = 1').run(b);
  }
  return { scanned: to - state.last_block, credited };
}

export function startWatcher(db, rpc, intervalMs = 15_000) {
  const tick = () => scan(db, rpc).catch((e) => console.error('watcher:', e.message));
  tick();
  return setInterval(tick, intervalMs);
}
