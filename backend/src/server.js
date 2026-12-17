import { createServer } from 'node:http';
import { pathToFileURL } from 'node:url';
import { config } from './config.js';
import { openDb } from './db.js';
import { checkTestCoins } from './testcoins.js';
import * as L from './ledger.js';
import { hashSeed } from './fair.js';
import { startWatcher, makeRpc } from './watcher.js';
import { makeChainlinkPrice, peekPrice } from './price.js';
import { coinflip } from './games/coinflip.js';
import { roulette } from './games/roulette.js';
import { plinko, TABLES as PLINKO_TABLES, ROWS as PLINKO_ROWS } from './games/plinko.js';
import { startCrash, crashStatus, cashOutCrash, sweepCrash } from './games/crash.js';
import { startMines, revealMine, cashOutMines, openMines } from './games/mines.js';
import { startBlackjack, actBlackjack, openBlackjack } from './games/blackjack.js';
import { joinJackpot, settleJackpot, jackpotView } from './games/jackpot.js';
import * as TB from './games/table.js';
import * as LB from './games/livebj.js';
import { leaderboard, ranks } from './leaderboard.js';
import { adminUser, adminStats, adminLocked, findUser } from './admin.js';
import { tip } from './tips.js';
import { dice, limbo, slots } from './games/instant.js';
import { keno, TABLES as KENO_TABLES } from './games/keno.js';
import { settleRace, raceView, setReferrer, claimReferral, referralView, rainDrop } from './social.js';
import { startBackups } from './backup.js';
import { reserveState } from './reserve.js';
import { startTelegram } from './telegram.js';
import { resetOne } from './staff.js';
import * as CR from './games/crates.js';
import { tumble, BUY_COST } from './games/tumble.js';
import { isStaff } from './ledger.js';
import { donate, checkDonation } from './donate.js';
import { startDonateBot } from './donatebot.js';

// Every route the API has. There is deliberately no withdraw, cash-out, sell or "set balance" route,
// no route can create coins, and every /admin route is read-only (GET). The one way coins move between
// players is POST /tip: paid coins only, with limits (src/tips.js). POST /staff/join only ever resets a current staff
// account (src/staffList.js) to its promo staff coins, and does nothing for anyone else. POST /donate only ever burns
// the player's own paid coins with a one-use code from the donation bot (src/donate.js): nobody receives anything.
// test/no-withdrawal.test.js enforces all of this.
const fresh = (db, u) => db.prepare('SELECT * FROM users WHERE id = ?').get(u.id);

export const HANDLERS = {
  'GET /me': (db, u) => {
    const s = L.stats(db, u.id), t = L.tierFor(s.wagered);
    const minCoins = config.minDepositUsd * config.unitsPerCoin;
    return {
      balance: u.balance, promo: u.promo_balance, paid: L.paidBalance(u), unitsPerCoin: config.unitsPerCoin, termsVersion: config.termsVersion,
      attested: !!u.age_verified && u.terms_version === config.termsVersion, locked: !!u.locked_at,
      ...s, tier: t.name, tierIndex: t.index, nextTier: t.next, rakebackRate: t.rakeback,
      rakeback: Math.floor(u.rakeback_milli / 1000), dailyAmount: t.daily,
      dailyEligible: s.deposited >= minCoins,
      dailyReadyInMs: u.daily_claimed_ms ? Math.max(0, config.dailyCooldownMs - (Date.now() - u.daily_claimed_ms)) : 0,
      tiers: config.tiers,
      settings: { showStat: u.show_stat, privateWallet: !!u.private_wallet, privateWagered: !!u.private_wagered, privateProfit: !!u.private_profit },
    };
  },
  'GET /balance': (db, u) => ({ balance: u.balance, promo: u.promo_balance, paid: L.paidBalance(u), tipLock: u.tip_lock, tippable: L.tippable(u) }),
  'POST /tip': (db, u, b) => tip(db, u.id, b.to, b.amount),
  // Donations: check first (changes nothing), then burn after the player confirms. Amount in units.
  'GET /donate/check': (db, u, b, q) => checkDonation(db, u.id, q.get('code'), Number(q.get('amount'))),
  'POST /donate': (db, u, b) => donate(db, u.id, b.code, b.amount),
  // A player joined. Staff (admins) are put back to their staff coins every time; for anyone else it does nothing.
  'POST /staff/join': (db, u) => (isStaff(u) ? { staff: true, ...resetOne(db, config, u.mc_uuid) } : { staff: false }),
  'GET /fair': (db, u) => ({ serverSeedHash: hashSeed(u.server_seed), clientSeed: u.client_seed, nonce: u.nonce }),
  'POST /fair/rotate': (db, u, b) => L.rotateSeed(db, u.id, b.clientSeed),
  'POST /attest': (db, u, b) => {
    if (b.confirm18 !== true) throw new Error('must confirm you are 18 or older');
    L.attest(db, u.id, b.termsVersion);
    return { ok: true, termsVersion: b.termsVersion };
  },
  'POST /lock': (db, u, b) => { L.lockAccount(db, u.id, b.reason); return { ok: true, locked: true }; },
  'GET /deposit': (db, u) => {
    const address = L.getDepositAddress(db, u);
    const p = peekPrice(); // null until the first price is read; the deposit address works regardless
    return {
      address, network: 'Ethereum mainnet', confirmations: config.confirmations,
      unitsPerCoin: config.unitsPerCoin, minDepositUsd: config.minDepositUsd,
      usdPerEth: p ? Number(p) / 1e8 : null,
      minDepositWei: p ? String(L.minDepositWei(p)) : null,
      note: '1 coin = $1, credited at the ETH price when your deposit confirms. Send ETH on Ethereum mainnet only (exchanges like Coinbase are fine). Coins are non-refundable and cannot be withdrawn.',
    };
  },
  'POST /settings': (db, u, b) => L.updateSettings(db, u.id, b),
  'POST /daily/claim': (db, u) => L.claimDaily(db, u.id),
  'POST /rakeback/claim': (db, u) => L.claimRakeback(db, u.id),

  // Menu games refuse to start while a physical game is open for this player (and the reverse below).
  'POST /bet/coinflip': (db, u, b) => menuGame(db, u) && L.placeBet(db, u.id, 'coinflip', b.wager, coinflip(b.side, b.wager)),
  'POST /bet/roulette': (db, u, b) => menuGame(db, u) && L.placeBet(db, u.id, 'roulette', b.wager, roulette(b.color, b.wager)),
  'POST /bet/plinko': (db, u, b) => menuGame(db, u) && L.placeBet(db, u.id, 'plinko', b.wager, plinko(b.risk, b.wager)),
  'POST /bet/plinko/multi': (db, u, b) => menuGame(db, u) && balls(b.count, () => L.placeBet(db, u.id, 'plinko', b.wager, plinko(b.risk, b.wager))),
  'POST /bet/dice': (db, u, b) => menuGame(db, u) && L.placeBet(db, u.id, 'dice', b.wager, dice(b.target, b.side, b.wager)),
  'POST /bet/limbo': (db, u, b) => menuGame(db, u) && L.placeBet(db, u.id, 'limbo', b.wager, limbo(b.target, b.wager)),
  'POST /bet/tumble': (db, u, b) => menuGame(db, u) && L.placeBet(db, u.id, 'slots', b.wager, tumble(b.wager)),
  'POST /bet/tumble/buy': (db, u, b) => menuGame(db, u) && L.placeBet(db, u.id, 'slots', b.bet * BUY_COST, tumble(b.bet * BUY_COST, true)),
  'POST /table/tumble': (db, u, b) => tableGame(db, u) && L.placeBet(db, u.id, 'slots', b.wager, tumble(b.wager)),
  'POST /table/tumble/buy': (db, u, b) => tableGame(db, u) && L.placeBet(db, u.id, 'slots', b.bet * BUY_COST, tumble(b.bet * BUY_COST, true)),
  'POST /bet/slots': (db, u, b) => menuGame(db, u) && L.placeBet(db, u.id, 'slots', b.wager, slots(b.wager)),
  'POST /table/horses': (db, u, b) => tableGame(db, u) && TB.betTableHorses(db, u.id, b.station, b.lane, b.wager),
  'POST /bet/keno': (db, u, b) => menuGame(db, u) && L.placeBet(db, u.id, 'keno', b.wager, keno(b.picks, b.risk, b.wager)),
  'POST /table/keno': (db, u, b) => tableGame(db, u) && L.placeBet(db, u.id, 'keno', b.wager, keno(b.picks, b.risk, b.wager)),
  'GET /keno/tables': () => ({ tables: KENO_TABLES }),
  'POST /table/dice': (db, u, b) => tableGame(db, u) && L.placeBet(db, u.id, 'dice', b.wager, dice(b.target, b.side, b.wager)),
  'POST /table/limbo': (db, u, b) => tableGame(db, u) && L.placeBet(db, u.id, 'limbo', b.wager, limbo(b.target, b.wager)),
  'POST /table/slots': (db, u, b) => tableGame(db, u) && L.placeBet(db, u.id, 'slots', b.wager, slots(b.wager)),
  'GET /crates': () => CR.cratesView(),
  'POST /bet/crates': (db, u, b) => menuGame(db, u) && L.placeBet(db, u.id, 'crates', CR.soloWager(b.crate, b.count ?? 1), CR.openCrates(b.crate, b.count ?? 1)),
  'POST /bet/crates/bots': (db, u, b) => menuGame(db, u) && L.placeBet(db, u.id, 'crates', CR.battleCost(b.crate, b.rounds), CR.botBattle(b.crate, b.seats, b.rounds)),
  'GET /crates/battles': (db) => CR.battlesView(db),
  'GET /crates/battle': (db, u, b, q) => CR.battleView(db, Number(q.get('id'))),
  'POST /crates/battle/create': (db, u, b) => CR.createBattle(db, u.id, b.crate, b.seats, b.rounds),
  'POST /crates/battle/join': (db, u, b) => CR.joinBattle(db, u.id, b.id),
  'POST /crates/battle/bots': (db, u, b) => CR.fillWithBots(db, u.id, b.id),
  'POST /crates/battle/cancel': (db, u, b) => CR.cancelBattle(db, u.id, b.id),
  'GET /race': (db, u) => raceView(db, u.id),
  'GET /referral': (db, u) => referralView(db, u),
  'POST /referral/set': (db, u, b) => setReferrer(db, u.id, b.code),
  'POST /referral/claim': (db, u) => claimReferral(db, u.id),
  'POST /rain': (db, u, b) => rainDrop(db, b.uuids),
  'GET /plinko/tables': () => ({ rows: PLINKO_ROWS, tables: PLINKO_TABLES }),
  'POST /bet/crash/start': (db, u, b) => menuGame(db, u) && startCrash(db, u.id, b.wager, b.autoCashout ?? null),
  'GET /bet/crash/status': (db, u, b, q) => crashStatus(db, Number(q.get('roundId')), u.id),
  'POST /bet/crash/cashout': (db, u, b) => cashOutCrash(db, b.roundId, u.id),
  'POST /bet/mines/start': (db, u, b) => menuGame(db, u) && startMines(db, u.id, b.wager, b.mines),
  'POST /bet/mines/reveal': (db, u, b) => revealMine(db, b.roundId, u.id, b.tile),
  'POST /bet/mines/cashout': (db, u, b) => cashOutMines(db, b.roundId, u.id),
  'GET /bet/mines/open': (db, u) => ({ round: openMines(db, u.id) }),
  'POST /bet/blackjack/start': (db, u, b) => menuGame(db, u) && startBlackjack(db, u.id, b.wager),
  'POST /bet/blackjack/action': (db, u, b) => actBlackjack(db, b.roundId, u.id, b.action),
  'GET /bet/blackjack/open': (db, u) => ({ round: openBlackjack(db, u.id) }),
  'GET /jackpot': (db) => { settleJackpot(db); return jackpotView(db); },
  'POST /jackpot/join': (db, u, b) => menuGame(db, u) && joinJackpot(db, u.id, b.wager),

  // Physical (in-world) stations. Reveal/cash-out of a physical mines round use the /bet/mines routes above.
  'GET /table/state': (db, u, b, q) => { TB.settleTables(db); return TB.tableView(db, q.get('station') ?? '', q.get('game') ?? '', u.id); },
  'POST /table/roulette/bet': (db, u, b) => tableGame(db, u) && TB.betTableRoulette(db, u.id, b.station, b.color, b.wager),
  'POST /table/crash/bet': (db, u, b) => tableGame(db, u) && TB.betTableCrash(db, u.id, b.station, b.wager, b.autoCashout ?? null),
  'POST /table/crash/cashout': (db, u, b) => TB.cashOutTableCrash(db, u.id, b.station),
  'POST /table/coinflip/open': (db, u, b) => tableGame(db, u) && TB.openTableCoinflip(db, u.id, b.station, b.side, b.wager),
  'POST /table/coinflip/join': (db, u, b) => tableGame(db, u) && TB.joinTableCoinflip(db, u.id, b.station),
  'POST /table/plinko': (db, u, b) => tableGame(db, u) && L.placeBet(db, u.id, 'plinko', b.wager, plinko(b.risk, b.wager)),
  'POST /table/plinko/multi': (db, u, b) => tableGame(db, u) && balls(b.count, () => L.placeBet(db, u.id, 'plinko', b.wager, plinko(b.risk, b.wager))),
  'GET /table/livebj': (db, u, b, q) => { LB.advanceLiveBlackjack(db); return LB.liveBlackjackView(db, q.get('station') ?? '', u.id); },
  'POST /table/livebj/bet': (db, u, b) => tableGame(db, u) && LB.betLiveBlackjack(db, u.id, b.station, b.seat, b.wager, { minWager: b.minWager, minTier: b.minTier, bjPays: b.bjPays }),
  'POST /table/livebj/act': (db, u, b) => LB.actLiveBlackjack(db, u.id, b.station, b.action),
  'POST /table/livebj/deal': (db, u, b) => LB.dealLiveBlackjack(db, b.station),
  'POST /table/livebj/leave': (db, u, b) => LB.leaveLiveBlackjack(db, u.id, b.station),
  'POST /coinflip/challenge': (db, u, b) => tableGame(db, u) && TB.challengeCoinflip(db, u.id, b.to, b.side, b.wager),
  'POST /coinflip/accept': (db, u, b) => tableGame(db, u) && TB.acceptCoinflip(db, u.id, b.from),
  'POST /coinflip/decline': (db, u, b) => TB.declineCoinflip(db, u.id, b.with),
  'POST /table/coinflip/cancel': (db, u, b) => TB.cancelTableCoinflip(db, u.id, b.station),
  'POST /table/mines/start': (db, u, b) => tableGame(db, u) && startMines(db, u.id, b.wager, b.mines, true),
  'GET /table/mines/open': (db, u) => ({ round: openMines(db, u.id, true) }),
  'POST /table/blackjack/start': (db, u, b) => tableGame(db, u) && startBlackjack(db, u.id, b.wager, true),
  'GET /table/blackjack/open': (db, u) => ({ round: openBlackjack(db, u.id, true) }),
  'GET /table/jackpot': (db, u, b, q) => { settleJackpot(db); return jackpotView(db, Date.now(), station(q.get('station'))); },
  'POST /table/jackpot/join': (db, u, b) => tableGame(db, u) && joinJackpot(db, u.id, b.wager, Date.now(), station(b.station)),

  'GET /leaderboard': (db, u, b, q) => leaderboard(db, q.get('board') ?? 'winners', q.get('period') ?? 'all', Number(q.get('page') ?? 0), u.id),
  'GET /ranks': (db, u, b, q) => {
    const target = q.get('target') ? findUser(db, q.get('target')) : u;
    return { name: target.name, ranks: ranks(db, target.id, q.get('period') ?? 'all', u.id) };
  },

  'GET /admin/user': (db, u, b, q) => adminUser(db, q.get('target') ?? ''),
  'GET /admin/stats': (db) => adminStats(db),
  'GET /admin/locked': (db) => ({ locked: adminLocked(db) }),
};
export const ROUTES = Object.keys(HANDLERS);

// Up to 10 plinko balls in one click: each ball is its own bet (own nonce, own reserve check). Stops at the
// first ball that is refused (balance, reserve) and returns the balls that dropped; nothing is half-done.
function balls(count, one) {
  if (!Number.isInteger(count) || count < 1 || count > 10) throw new Error('drop 1 to 10 balls at once');
  const out = []; let error = null;
  for (let i = 0; i < count; i++) {
    try { out.push(one()); } catch (e) { if (!out.length) throw e; error = e.message; break; }
  }
  return { balls: out, error, balance: out[out.length - 1].balance };
}
function menuGame(db, u) { TB.assertNotPhysical(db, u.id); return true; }
function tableGame(db, u) { TB.assertNotMenu(db, u.id); return true; }
// Physical jackpot stations get their own pots; 'menu' is reserved for the /jackpot menu.
function station(s) { if (!s || s === 'menu' || !/^[a-z0-9_-]{1,29}$/.test(s)) throw new Error('invalid station'); return 'st-' + s; }

export function createApp(db) {
  return createServer(async (req, res) => {
    const send = (code, body) => { res.writeHead(code, { 'content-type': 'application/json' }); res.end(JSON.stringify(body)); };
    try {
      if (req.headers['x-plugin-key'] !== config.pluginKey) return send(401, { error: 'unauthorized' });
      const url = new URL(req.url, 'http://x');
      const handler = HANDLERS[`${req.method} ${url.pathname}`];
      if (!handler) return send(404, { error: 'not found' });
      const uuid = url.searchParams.get('uuid');
      if (!uuid) return send(400, { error: 'uuid required' });
      let body = {};
      if (req.method === 'POST') { let raw = ''; for await (const c of req) raw += c; body = JSON.parse(raw || '{}'); }
      const user = L.getOrCreateUser(db, uuid, url.searchParams.get('name'));
      return send(200, handler(db, fresh(db, user), body, url.searchParams));
    } catch (e) {
      return send(400, { error: e.message });
    }
  });
}

// pathToFileURL makes this check work on Windows paths too.
if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  const db = openDb(config.dbPath);
  checkTestCoins(db, config.testServer);
  if (config.testServer) console.warn('TEST SERVER (TEST_SERVER=1): free test coins are allowed. Never use this database live.');
  if (config.rpcUrl) {
    const getPrice = makeChainlinkPrice(makeRpc(config.rpcUrl));
    const refresh = () => getPrice().catch((e) => console.error('price:', e.message));
    refresh(); setInterval(refresh, 60_000);
    startWatcher(db, makeRpc(config.rpcUrl), getPrice);
  }
  else console.warn('RPC_URL not set: deposit watcher disabled');
  if (config.pluginKey === 'dev-only-change-me') console.warn('PLUGIN_KEY is not set: using an insecure default');
  setInterval(() => { try { settleJackpot(db); sweepCrash(db); TB.settleTables(db); LB.advanceLiveBlackjack(db); CR.expireBattles(db); } catch (e) { console.error('games:', e.message); } }, 1000);
  setInterval(() => { try { const r = settleRace(db); if (r) console.log('race paid:', JSON.stringify(r)); } catch (e) { console.error('race:', e.message); } }, 60_000);
  startBackups(db, config.backup);
  const rs = reserveState(db);
  if (rs.start + rs.adjustments <= 0) console.warn('No house reserve recorded (RESERVE_START): paid-coin bets are refused until the reserve covers them');
  console.log(`reserve: total ${rs.total}, owed ${rs.liabilities}, available ${rs.available} (units)`);
  startTelegram(db);
  startDonateBot(db);
  createApp(db).listen(config.port, config.host, () => console.log(`BlockBet API on ${config.host}:${config.port}`));
}
