// Weekly wager race, Stake-style referrals and chat rain.
//  - Race: 0.5% of the week's paid-coin wagering is shared by the top 10 wagerers (Monday-Monday, UTC).
//  - Referrals: a referrer earns 10% of the house edge on everything their referred players wager with paid coins.
//  - Race prizes and referral earnings are real coins, tip-locked until wagered (like rakeback).
//  - Rain: a small amount of promo coins split between depositors who chatted recently, at most once per interval.
import { config } from './config.js';
import { tx, credit, assertCanPlay, stats, isStaff } from './ledger.js';

const DAY = 86_400_000;
const sqlTime = (ms) => new Date(ms).toISOString().slice(0, 19).replace('T', ' ');

// ------------------------------------------------------------------ race
export function weekStart(now = Date.now()) {
  const d = new Date(now);
  const midnight = Date.UTC(d.getUTCFullYear(), d.getUTCMonth(), d.getUTCDate());
  return midnight - ((d.getUTCDay() + 6) % 7) * DAY;     // Monday 00:00 UTC
}

function standings(db, start) {
  const rows = db.prepare(`SELECT b.user_id id, u.name, u.mc_uuid, u.private_wagered priv, SUM(b.wager - b.promo) w
    FROM bets b JOIN users u ON u.id = b.user_id
    WHERE b.created_at >= ? AND b.created_at < ? AND u.locked_at IS NULL
    GROUP BY b.user_id HAVING w > 0 ORDER BY w DESC, b.user_id`).all(sqlTime(start), sqlTime(start + 7 * DAY))
    .filter((r) => !isStaff(r));   // staff never win race prizes
  const total = rows.reduce((a, r) => a + r.w, 0);
  return { rows, pool: Math.floor(total * config.race.poolShare) };
}

const prizeOf = (pool, i) => (i < config.race.split.length ? Math.floor(pool * config.race.split[i]) : 0);

/** Pay out every finished week that hasn't been paid yet. Safe to call often. */
export function settleRace(db, now = Date.now()) {
  const last = weekStart(now) - 7 * DAY;
  if (db.prepare('SELECT 1 FROM race_weeks WHERE week_start = ?').get(last)) return null;
  return tx(db, () => {
    const { rows, pool } = standings(db, last);
    db.prepare('INSERT INTO race_weeks (week_start, pool, settled_ms) VALUES (?,?,?)').run(last, pool, now);
    rows.slice(0, config.race.split.length).forEach((r, i) => {
      const prize = prizeOf(pool, i);
      if (prize <= 0) return;
      credit(db, r.id, prize, 0, 'bonus', 'race:' + last);
      db.prepare('UPDATE users SET tip_lock = tip_lock + ? WHERE id = ?').run(prize, r.id);
      db.prepare('INSERT INTO race_payouts (week_start, user_id, rank, wagered, prize) VALUES (?,?,?,?,?)').run(last, r.id, i + 1, r.w, prize);
    });
    return { week: last, pool, winners: Math.min(rows.length, config.race.split.length) };
  });
}

export function raceView(db, viewerId, now = Date.now()) {
  const start = weekStart(now);
  const { rows, pool } = standings(db, start);
  const show = (r, i) => ({ rank: i + 1, name: r.priv && r.id !== viewerId ? null : r.name, hidden: !!r.priv && r.id !== viewerId, wagered: r.w, prize: prizeOf(pool, i) });
  const mine = rows.findIndex((r) => r.id === viewerId);
  const lastWeek = db.prepare(`SELECT p.rank, p.prize, p.wagered, u.name, u.private_wagered priv, u.id FROM race_payouts p JOIN users u ON u.id = p.user_id
    WHERE p.week_start = ? ORDER BY p.rank`).all(start - 7 * DAY).map((r) => ({ rank: r.rank, prize: r.prize, wagered: r.wagered, name: r.priv && r.id !== viewerId ? null : r.name }));
  return {
    weekStart: start, endsInMs: start + 7 * DAY - now, pool, split: config.race.split,
    top: rows.slice(0, config.race.split.length).map(show),
    me: mine >= 0 ? { rank: mine + 1, wagered: rows[mine].w, prize: prizeOf(pool, mine) } : null,
    lastWeek,
  };
}

// ------------------------------------------------------------------ referrals
export function setReferrer(db, userId, code) {
  return tx(db, () => {
    const u = db.prepare('SELECT * FROM users WHERE id = ?').get(userId);
    assertCanPlay(u);
    if (u.referrer_id) throw new Error('you already have a referrer');
    if (stats(db, u.id).deposited > 0) throw new Error('a referral code can only be used before your first deposit');
    const r = db.prepare('SELECT * FROM users WHERE lower(name) = lower(?)').get(String(code ?? '').trim());
    if (!r) throw new Error('no player with that referral code');
    if (r.id === u.id) throw new Error('you cannot refer yourself');
    if (r.referrer_id === u.id) throw new Error('that player was referred by you');
    db.prepare('UPDATE users SET referrer_id = ? WHERE id = ?').run(r.id, u.id);
    return { referrer: r.name };
  });
}

// Referral earnings accrue in recordBet (ledger.js) on every paid wager.

export function claimReferral(db, userId) {
  return tx(db, () => {
    const u = db.prepare('SELECT * FROM users WHERE id = ?').get(userId);
    assertCanPlay(u);
    const coins = Math.floor(u.ref_milli / 1000);
    if (coins < 1) throw new Error('no referral earnings to claim yet');
    db.prepare('UPDATE users SET ref_milli = ref_milli - ?, tip_lock = tip_lock + ? WHERE id = ?').run(coins * 1000, coins, userId);
    credit(db, userId, coins, 0, 'bonus', 'referral');
    return { amount: coins };
  });
}

export function referralView(db, u) {
  const ref = u.referrer_id ? db.prepare('SELECT name FROM users WHERE id = ?').get(u.referrer_id) : null;
  return {
    code: u.name, referrer: ref?.name ?? null, canSetReferrer: !u.referrer_id && stats(db, u.id).deposited <= 0,
    referred: db.prepare('SELECT COUNT(*) c FROM users WHERE referrer_id = ?').get(u.id).c,
    pending: Math.floor(u.ref_milli / 1000), earnedTotal: Math.floor(u.ref_earned_milli / 1000), share: config.referral.share,
  };
}

// ------------------------------------------------------------------ rain
/**
 * Split config.rain.amount promo coins between the given players (who chatted recently, the plugin
 * decides who). Only depositors who accepted the terms and aren't locked get a share. At most one rain
 * per config.rain.everyMs, enforced here, so a leaked plugin key can't make it rain more.
 */
export function rainDrop(db, uuids, now = Date.now()) {
  return tx(db, () => {
    const last = db.prepare('SELECT MAX(created_ms) t FROM rain_drops').get().t ?? 0;
    if (now - last < config.rain.everyMs - 60_000) throw new Error('it rained recently');
    const list = [...new Set((uuids ?? []).map(String))].slice(0, 200);
    const users = list.map((x) => db.prepare('SELECT * FROM users WHERE mc_uuid = ?').get(x))
      .filter((u) => u && !u.locked_at && u.age_verified && u.terms_version === config.termsVersion && stats(db, u.id).deposited > 0);
    const each = users.length ? Math.floor(config.rain.amount / users.length) : 0;
    db.prepare('INSERT INTO rain_drops (created_ms, players, each_amount) VALUES (?,?,?)').run(now, users.length, each);
    if (each > 0) for (const u of users) credit(db, u.id, each, each, 'bonus', 'rain');
    return { players: users.map((u) => ({ uuid: u.mc_uuid, name: u.name })), each, total: each * users.length };
  });
}
