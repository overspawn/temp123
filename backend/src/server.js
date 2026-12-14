import { createServer } from 'node:http';
import { config } from './config.js';
import { openDb } from './db.js';
import { getOrCreateUser, placeBet, attest, lockAccount } from './ledger.js';
import { hashSeed } from './fair.js';
import { coinflip } from './games/coinflip.js';

// The complete public API. There is deliberately no withdraw, transfer, gift or
// sell route. test/no-withdrawal.test.js fails if one is ever added.
export const ROUTES = ['GET /balance', 'POST /attest', 'POST /lock', 'POST /bet/coinflip', 'GET /fair'];

export function createApp(db) {
  return createServer(async (req, res) => {
    const send = (code, body) => {
      res.writeHead(code, { 'content-type': 'application/json' });
      res.end(JSON.stringify(body));
    };
    try {
      if (req.headers['x-plugin-key'] !== config.pluginKey) return send(401, { error: 'unauthorized' });
      const url = new URL(req.url, 'http://x');
      const uuid = url.searchParams.get('uuid');
      if (!uuid) return send(400, { error: 'uuid required' });
      const user = getOrCreateUser(db, uuid);
      const route = `${req.method} ${url.pathname}`;

      if (route === 'GET /balance') return send(200, { balance: user.balance });
      if (route === 'GET /fair')
        return send(200, { serverSeedHash: hashSeed(user.server_seed), clientSeed: user.client_seed, nonce: user.nonce });
      if (route === 'POST /attest') {
        let raw = ''; for await (const c of req) raw += c;
        const { confirm18, termsVersion } = JSON.parse(raw || '{}');
        if (confirm18 !== true) return send(400, { error: 'must confirm you are 18 or older' });
        attest(db, user.id, termsVersion);
        return send(200, { ok: true, termsVersion });
      }
      if (route === 'POST /lock') {
        let raw = ''; for await (const c of req) raw += c;
        const { reason } = JSON.parse(raw || '{}');
        lockAccount(db, user.id, reason);
        return send(200, { ok: true, locked: true });
      }
      if (route === 'POST /bet/coinflip') {
        let raw = ''; for await (const c of req) raw += c;
        const { side, wager } = JSON.parse(raw || '{}');
        return send(200, placeBet(db, user.id, 'coinflip', wager, coinflip(side, wager), hashSeed));
      }
      return send(404, { error: 'not found' });
    } catch (e) {
      return send(400, { error: e.message });
    }
  });
}

if (import.meta.url === `file://${process.argv[1]}`) {
  createApp(openDb(config.dbPath)).listen(config.port, () => console.log(`BlockBet API on :${config.port}`));
}
