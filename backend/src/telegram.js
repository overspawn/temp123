// Private, READ-ONLY Telegram bot for the owners: reserve, liabilities, exposure, profit and stats, plus alerts.
//
//  - Answers only Telegram user ids listed in TELEGRAM_ADMIN_IDS, in a private chat or in the one staff group set
//    in TELEGRAM_STAFF_CHAT; everyone else, and every other group, is ignored without a reply.
//    /chatid (admins only, anywhere) tells you a group's id to put in TELEGRAM_STAFF_CHAT.
//  - Only reads the database (no INSERT/UPDATE/DELETE in this file; test/reserve.test.js checks).
//  - Shows totals only: never player names, uuids, deposit addresses, transaction hashes, keys or the xpub.
//  - Talks to api.telegram.org only; the token is never logged.
import { config } from './config.js';
import { reserveState, profit, gameStats, depositStats, reconcile } from './reserve.js';
import { liveTableExposure } from './games/table.js';

const c = (u) => (u / config.unitsPerCoin).toLocaleString('en-US', { minimumFractionDigits: 2, maximumFractionDigits: 2 });
const pct = (x) => (x * 100).toFixed(2) + '%';

// ------------------------------------------------------------------ replies (pure: db in, text out)

function reserveText(db) {
  const s = reserveState(db), r = config.reserve;
  return ['Reserve (coins, 1 coin = $1)',
    `Starting reserve: ${c(s.start)}`, `Adjustments: ${c(s.adjustments)}`, `ETH deposits: ${c(s.deposits)}`,
    `Total reserve: ${c(s.total)}`, `Owed to players: ${c(s.liabilities)}`, `House capital: ${c(s.houseCapital)}`,
    `Open bets could pay: ${c(s.exposure)}`, `Available: ${c(s.available)}`, '',
    `Limits: one bet may risk ${pct(r.betShare)} (${c(Math.max(0, s.available * r.betShare))}), one table round ${pct(r.roundShare)} (${c(Math.max(0, s.available * r.roundShare))}).`,
  ].join('\n');
}

function liabilitiesText(db) {
  const s = reserveState(db);
  const promo = db.prepare('SELECT COALESCE(SUM(promo_balance),0) p FROM users').get().p;
  return ['Liabilities (paid coins)',
    `Player balances: ${c(s.paidBalances)}`, `Unclaimed rakeback: ${c(s.rakebackOwed)}`, `Unclaimed referral earnings: ${c(s.referralOwed)}`,
    `Total owed: ${c(s.liabilities)}`, `Open bets could still pay: ${c(s.exposure)}`, '',
    `Promo coins in balances: ${c(promo)} (not real money, not counted)`].join('\n');
}

function exposureText(db) {
  const s = reserveState(db);
  const solo = db.prepare("SELECT game, COUNT(*) n, SUM(exposure) e FROM rounds WHERE status = 'open' AND exposure > 0 GROUP BY game").all();
  const tables = liveTableExposure(db);
  const lines = ['Exposure: the most open bets could pay out (paid coins)', `Total: ${c(s.exposure)} of ${c(s.available + s.exposure)} capital`];
  for (const g of solo) lines.push(`${g.game}: ${g.n} open, up to ${c(g.e)}`);
  for (const t of tables) lines.push(`${t.game} at ${t.station}: worst case ${c(t.worst)} against ${c(t.paidStakes)} staked`);
  if (!solo.length && !tables.length) lines.push('No open bets.');
  return lines.join('\n');
}

function profitText(db) {
  const p = profit(db);
  const row = (label, x) => `${label}: ${c(x.net)} net (${c(x.betProfit)} from bets - ${c(x.bonuses)} bonuses) on ${c(x.paidWagered)} wagered` +
    (x.paidWagered ? `, edge ${pct(x.betProfit / x.paidWagered)}` : '');
  return ['House profit (paid coins)', row('24 hours', p.day), row('7 days', p.week), row('30 days', p.month), row('All time', p.all)].join('\n');
}

function statsText(db) {
  const d = depositStats(db);
  const lines = ['Deposits', `24 hours: ${c(d.day.c)} (${d.day.n})`, `7 days: ${c(d.week.c)} (${d.week.n})`,
    `30 days: ${c(d.month.c)} (${d.month.n})`, `All time: ${c(d.all.c)} (${d.all.n}) from ${d.depositors} depositors`, '', 'Games, last 30 days (paid coins)'];
  const games = gameStats(db);
  for (const g of games) lines.push(`${g.game}: ${g.bets} bets, ${c(g.paidWagered)} wagered, ${c(g.paidProfit)} profit` +
    (g.paidWagered ? ` (${pct(g.paidProfit / g.paidWagered)})` : '') + `, biggest payout ${c(g.biggestPayout)}`);
  if (!games.length) lines.push('No bets yet.');
  return lines.join('\n');
}

const HELP = 'Commands: /reserve /liabilities /exposure /profit /stats /chatid';
const COMMANDS = { reserve: reserveText, liabilities: liabilitiesText, exposure: exposureText, profit: profitText, stats: statsText };

/** The reply to a message, or null to ignore it (not an admin, or not a private chat / the staff group). */
export function replyTo(db, msg, admins = config.telegram.admins, staffChat = config.telegram.staffChat) {
  if (!msg?.text || !admins.includes(String(msg.from?.id))) return null;
  const cmd = msg.text.trim().split(/[\s@]/)[0].replace(/^\//, '').toLowerCase();
  if (cmd === 'chatid') return `This chat's id: ${msg.chat?.id}`;
  if (msg.chat?.type !== 'private' && String(msg.chat?.id) !== staffChat) return null;
  const f = COMMANDS[cmd];
  return f ? f(db) : HELP;
}

// ------------------------------------------------------------------ alerts

/** Alerts due now. state carries what was already sent between calls (start with {}). */
export function checkAlerts(db, state, now = Date.now(), t = config.telegram) {
  const out = [];
  const due = (key, on, text) => {
    if (!on) { if (key in state) out.push(`Cleared: ${key}`); delete state[key]; return; }
    if (!(key in state) || now - state[key] >= t.repeatMs) { state[key] = now; out.push(text); }
  };
  const s = reserveState(db);
  due('low reserve', s.available < t.lowReserve, `Low reserve: available capital is ${c(s.available)} (alert below ${c(t.lowReserve)}).`);
  const capital = s.available + s.exposure;
  due('high exposure', s.exposure > 0 && s.exposure > t.exposureShare * capital,
    `High exposure: open bets could pay ${c(s.exposure)}, ${capital > 0 ? pct(s.exposure / capital) : 'all'} of capital.`);
  const bad = reconcile(db);
  due('accounting', bad.length > 0, `Accounting discrepancy:\n- ${bad.join('\n- ')}`);
  // big wins since the last check (paid coins only; no player details)
  if (state.lastBet === undefined) state.lastBet = db.prepare('SELECT COALESCE(MAX(id),0) m FROM bets').get().m;
  const rows = db.prepare(`SELECT id, game, wager, payout, promo FROM bets WHERE id > ? ORDER BY id`).all(state.lastBet);
  for (const b of rows) {
    state.lastBet = b.id;
    const paidWin = (b.payout - Math.floor(b.payout * b.promo / b.wager)) - (b.wager - b.promo);
    if (b.wager > 0 && paidWin >= t.bigPayout)
      out.push(`Large payout: ${b.game} paid ${c(b.payout)} on a ${c(b.wager)} bet (${(b.payout / b.wager).toFixed(2)}x), house down ${c(paidWin)}.`);
  }
  out.push(...winnerAlerts(db, state, now, t, s));
  return out;
}

// Players up a lot of paid coins in the last 24 hours, and lucky streaks. Players are shown by their
// account number only (scripts/games.js on the server lists numbers with names), never by name.
function winnerAlerts(db, state, now, t, s) {
  const out = [];
  const since = new Date(now - 86_400_000).toISOString().slice(0, 19).replace('T', ' ');
  const rows = db.prepare(`SELECT user_id, COUNT(*) n, SUM(wager - promo) staked,
      SUM(payout - CASE WHEN wager > 0 THEN payout * promo / wager ELSE 0 END) back
    FROM bets WHERE created_at >= ? AND wager > promo GROUP BY user_id`).all(since);
  const limit = Math.max(t.winnerMin, Math.min(t.winnerCap, Math.floor(t.winnerShare * (s.available + s.exposure))));
  const seen = (state.winners ??= {}), streaks = (state.streaks ??= {});
  for (const r of rows) {
    const net = Math.floor(r.back) - r.staked;
    const id = r.user_id;
    if (net >= limit && (!seen[id] || net >= 2 * seen[id])) {
      out.push(`Player #${id} is up ${c(net)} paid coins in the last 24 hours (${r.n} bets, ${c(r.staked)} staked, ${pct(r.back / r.staked)} back). Alert level ${c(limit)}.`);
      seen[id] = net;
    } else if (net < limit) delete seen[id];
    const lucky = r.n >= t.streakBets && r.back >= t.streakReturn * r.staked && net >= t.streakMin;
    if (lucky && (!streaks[id] || now - streaks[id] >= 86_400_000)) {
      out.push(`Lucky streak: player #${id} got back ${pct(r.back / r.staked)} of ${c(r.staked)} staked over ${r.n} bets in 24 hours (up ${c(net)}).`);
      streaks[id] = now;
    }
  }
  return out;
}

// ------------------------------------------------------------------ connection

export function startTelegram(db, { token = config.telegram.token, admins = config.telegram.admins, staffChat = config.telegram.staffChat, fetchImpl = fetch, log = console } = {}) {
  if (!token) return null;
  if (!admins.length) { log.warn('TELEGRAM_BOT_TOKEN is set but TELEGRAM_ADMIN_IDS is empty: the bot stays off'); return null; }
  const api = async (method, body) => {
    const r = await fetchImpl(`https://api.telegram.org/bot${token}/${method}`, {
      method: 'POST', headers: { 'content-type': 'application/json' }, body: JSON.stringify(body) });
    const j = await r.json();
    if (!j.ok) throw new Error(`telegram ${method}: ${j.description ?? r.status}`);
    return j.result;
  };
  const send = (chatId, text) => api('sendMessage', { chat_id: chatId, text: text.slice(0, 4000) })
    .catch((e) => log.error('telegram:', e.message));
  let offset = 0, stopped = false;
  (async () => {
    await api('setMyCommands', { commands: Object.keys(COMMANDS).map((k) => ({ command: k, description: k })) }).catch(() => {});
    while (!stopped) {
      try {
        for (const u of await api('getUpdates', { offset, timeout: 30, allowed_updates: ['message'] })) {
          offset = u.update_id + 1;
          const text = (() => { try { return replyTo(db, u.message, admins, staffChat); } catch (e) { return 'Error: ' + e.message; } })();
          if (text) await send(u.message.chat.id, text);
        }
      } catch (e) { log.error('telegram:', e.message); await new Promise((r) => setTimeout(r, 5000)); }
    }
  })();
  const alertState = {};
  const timer = setInterval(() => {
    try { for (const a of checkAlerts(db, alertState)) for (const id of staffChat ? [staffChat] : admins) send(id, a); }
    catch (e) { log.error('telegram alerts:', e.message); }
  }, 60_000);
  return { stop() { stopped = true; clearInterval(timer); } };
}
