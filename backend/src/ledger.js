import { config } from './config.js';
import { staffUuids } from './staffList.js';
import { newSeed, hashSeed } from './fair.js';
import { deriveAddress } from './hd.js';
import { payoutAt } from './fair.js';
import { assertCovered, coveredMultiplier, paidRoom, paidPart, ReserveError } from './reserve.js';

// Run fn atomically. Nested calls join the outer transaction.
let depth = 0;
export const tx = (db, fn) => {
  if (depth > 0) return fn();
  db.exec('BEGIN IMMEDIATE');
  depth++;
  try { const r = fn(); depth--; db.exec('COMMIT'); return r; }
  catch (e) { depth--; db.exec('ROLLBACK'); throw e; }
};

const userById = (db, id) => db.prepare('SELECT * FROM users WHERE id = ?').get(id);

// ---------- promo coins ----------
// A player's balance can hold promo coins: given for advertising, development, giveaways, bonuses,
// never paid for with ETH. They look like any other coin, but promo_balance tracks how many there are:
//  - house games spend promo coins first, and the promo share of a wager comes back as promo
//    in the same share of the payout (promo in, promo out: they never turn into paid coins);
//  - player-vs-player games (coinflip tables, jackpot) and tips only take paid coins.
// Every ledger row records its promo part, so SUM(ledger.promo) = promo_balance for every user.

export const paidBalance = (u) => u.balance - u.promo_balance;
/** Staff accounts (STAFF_UUIDS) hold staff coins only and never earn anything with real value. */
export const isStaff = (u) => !!u && staffUuids().has(String(u.mc_uuid).toLowerCase());
// Paid coins that can be tipped right now (claimed rakeback has to be wagered first).
export const tippable = (u) => Math.max(0, u.balance - u.promo_balance - (u.tip_lock ?? 0));
export const promoShare = (payout, wager, promo) => (wager > 0 && promo > 0 ? Math.floor(payout * promo / wager) : 0);

/** Take a wager. Returns the promo part of it. pvp: paid coins only. Call inside a transaction. */
export function takeWager(db, u, wager, ref, { pvp = false } = {}) {
  if (pvp ? paidBalance(u) < wager : u.balance < wager) {
    if (pvp && u.balance >= wager) throw new Error('promo coins can only be played against the house: this game needs paid coins');
    throw new Error('insufficient balance');
  }
  const promo = pvp ? 0 : Math.min(u.promo_balance, wager);
  // paid coins wagered wear down the rakeback that still has to be played through before tipping
  db.prepare('UPDATE users SET balance = balance - ?, promo_balance = promo_balance - ?, tip_lock = MAX(0, tip_lock - ?) WHERE id = ?')
    .run(wager, promo, wager - promo, u.id);
  db.prepare("INSERT INTO ledger (user_id,kind,amount,ref,promo) VALUES (?, 'bet', ?, ?, ?)").run(u.id, -wager, ref, -promo);
  return promo;
}

/** Credit coins of which `promo` are promo coins. kind: win, refund or bonus. Call inside a transaction. */
export function credit(db, userId, amount, promo, kind, ref) {
  if (amount <= 0) return;
  promo = Math.max(0, Math.min(promo, amount));
  db.prepare('UPDATE users SET balance = balance + ?, promo_balance = promo_balance + ? WHERE id = ?').run(amount, promo, userId);
  db.prepare('INSERT INTO ledger (user_id,kind,amount,ref,promo) VALUES (?,?,?,?,?)').run(userId, kind, amount, ref, promo);
}

export function getOrCreateUser(db, mcUuid, name = null) {
  let u = db.prepare('SELECT * FROM users WHERE mc_uuid = ?').get(mcUuid);
  if (!u) {
    db.prepare('INSERT INTO users (mc_uuid, server_seed, client_seed, name) VALUES (?,?,?,?)')
      .run(mcUuid, newSeed(), newSeed().slice(0, 16), name);
    u = db.prepare('SELECT * FROM users WHERE mc_uuid = ?').get(mcUuid);
  } else if (name && u.name !== name) {
    db.prepare('UPDATE users SET name = ? WHERE id = ?').run(name, u.id);
    u.name = name;
  }
  return u;
}

// ---------- terms, lock ----------

// Permanent self-exclusion / "I'm under 18" report. Irreversible: the account can never
// bet, deposit or re-attest, and remaining coins are forfeited.
export function lockAccount(db, userId, reason) {
  if (!['under18', 'self_exclude'].includes(reason)) throw new Error('invalid reason');
  db.prepare("UPDATE users SET locked_at = COALESCE(locked_at, datetime('now')), lock_reason = COALESCE(lock_reason, ?) WHERE id = ?")
    .run(reason, userId);
}

// Self-attestation from the in-game popup. No ID check is performed.
export function attest(db, userId, termsVersion) {
  if (userById(db, userId).locked_at) throw new Error('account is permanently locked');
  if (termsVersion !== config.termsVersion) throw new Error('outdated terms version');
  tx(db, () => {
    db.prepare("UPDATE users SET age_verified = 1, attested_at = datetime('now'), terms_version = ? WHERE id = ?")
      .run(termsVersion, userId);
    db.prepare('INSERT INTO attestations (user_id, terms_version) VALUES (?, ?)').run(userId, termsVersion);
  });
}

export function assertCanPlay(u) {
  if (u.locked_at) throw new Error('account is permanently locked');
  if (!u.age_verified || u.terms_version !== config.termsVersion)
    throw new Error('you must confirm you are 18+ and accept the current terms');
}

// ---------- deposits ----------

export function getDepositAddress(db, user) {
  assertCanPlay(user);
  if (user.deposit_address) return user.deposit_address;
  const addr = deriveAddress(config.depositXpub, user.id);
  db.prepare('UPDATE users SET deposit_address = ? WHERE id = ?').run(addr, user.id);
  return addr;
}

// priceE8 = USD per ETH times 1e8 (Chainlink's format), as a BigInt.
// Units credited = USD value of the deposit in units (default 0.01 coin = $0.01), rounded down.
export const weiToUnits = (wei, priceE8) =>
  Number((BigInt(wei) * BigInt(priceE8) * BigInt(config.unitsPerCoin)) / 10n ** 26n);

// Smallest transfer (in wei) worth at least the minimum deposit at this price.
export function minDepositWei(priceE8) {
  const cents = BigInt(Math.round(config.minDepositUsd * 100));
  const d = BigInt(priceE8);
  return (cents * 10n ** 24n + d - 1n) / d;
}

// Credit a confirmed on-chain deposit exactly once at the given ETH/USD price.
// Returns units credited, or 0 if seen. key: unique id per transfer.
// legacyHash: plain tx hash recorded by older versions.
export function creditDeposit(db, userId, key, wei, priceE8, legacyHash = null) {
  if (!priceE8 || BigInt(priceE8) <= 0n) throw new Error('no ETH price: refusing to credit a deposit');
  return tx(db, () => {
    if (db.prepare('SELECT 1 FROM deposits WHERE tx_hash = ?').get(key)) return 0;
    if (legacyHash && legacyHash !== key && db.prepare('SELECT 1 FROM deposits WHERE tx_hash = ?').get(legacyHash)) return 0;
    // Deposits to a locked account are recorded for review but credit nothing.
    if (userById(db, userId).locked_at) {
      db.prepare('INSERT INTO deposits (tx_hash,user_id,wei,coins) VALUES (?,?,?,0)').run(key, userId, String(wei));
      return 0;
    }
    const coins = weiToUnits(wei, priceE8);
    if (coins <= 0) return 0;
    db.prepare('INSERT INTO deposits (tx_hash,user_id,wei,coins,price_e8) VALUES (?,?,?,?,?)').run(key, userId, String(wei), coins, String(priceE8));
    db.prepare('UPDATE users SET balance = balance + ? WHERE id = ?').run(coins, userId);
    db.prepare("INSERT INTO ledger (user_id,kind,amount,ref) VALUES (?, 'deposit', ?, ?)").run(userId, coins, key);
    return coins;
  });
}

// A transfer below the minimum: remember it, and credit all of them together once their
// total reaches the minimum. Returns coins credited now (0 if still below).
export function recordSmallDeposit(db, userId, key, wei, priceE8) {
  return tx(db, () => {
    if (db.prepare('SELECT 1 FROM deposits WHERE tx_hash = ?').get(key)) return 0;
    db.prepare('INSERT OR IGNORE INTO small_deposits (key,user_id,wei) VALUES (?,?,?)').run(key, userId, String(wei));
    const pending = db.prepare('SELECT key, wei FROM small_deposits WHERE user_id = ? AND batch IS NULL ORDER BY key').all(userId);
    const total = pending.reduce((a, p) => a + BigInt(p.wei), 0n);
    if (total < minDepositWei(priceE8)) return 0;
    const batch = 'batch:' + pending.map((p) => p.key).join(',');
    const coins = creditDeposit(db, userId, batch, total, priceE8);
    db.prepare(`UPDATE small_deposits SET batch = ? WHERE user_id = ? AND batch IS NULL`).run(batch, userId);
    return coins;
  });
}

// ---------- tiers, stats ----------

export function stats(db, userId) {
  const r = db.prepare(`SELECT COALESCE(SUM(wager),0) wagered, COALESCE(SUM(payout - wager),0) profit, COUNT(*) bets
                        FROM bets WHERE user_id = ?`).get(userId);
  const dep = db.prepare('SELECT COALESCE(SUM(coins),0) c FROM deposits WHERE user_id = ?').get(userId).c;
  return { wagered: r.wagered, profit: r.profit, bets: r.bets, deposited: dep };
}

export function tierFor(wagered) {
  let i = 0;
  config.tiers.forEach((t, j) => { if (wagered >= t.minWagered) i = j; });
  const next = config.tiers[i + 1] ?? null;
  return { index: i, ...config.tiers[i], next: next && { name: next.name, minWagered: next.minWagered } };
}

// ---------- recording bets ----------

// Insert the bet row and accrue rakeback. Call inside a transaction after balances moved.
export function recordBet(db, u, game, wager, payout, result, nonce, seedHash, clientSeed, promo = 0) {
  db.prepare(`INSERT INTO bets (user_id,game,wager,payout,server_seed_hash,client_seed,nonce,result,promo)
              VALUES (?,?,?,?,?,?,?,?,?)`).run(u.id, game, wager, payout, seedHash, clientSeed, nonce, String(result), promo);
  const wageredBefore = db.prepare('SELECT COALESCE(SUM(wager),0) w FROM bets WHERE user_id = ?').get(u.id).w - wager;
  const rate = tierFor(wageredBefore).rakeback;
  const milli = Math.floor(wager * (config.edge[game] ?? config.houseEdge) * rate * 1000);
  if (milli > 0 && !isStaff(u)) db.prepare('UPDATE users SET rakeback_milli = rakeback_milli + ? WHERE id = ?').run(milli, u.id);
  // Stake-style referrals: the referrer earns a share of the house edge on this player's paid wagers.
  const ref = db.prepare('SELECT referrer_id FROM users WHERE id = ?').get(u.id).referrer_id;
  if (ref && !isStaff(db.prepare('SELECT mc_uuid FROM users WHERE id = ?').get(ref))) {
    const rm = Math.floor((wager - promo) * (config.edge[game] ?? config.houseEdge) * config.referral.share * 1000);
    if (rm > 0) db.prepare('UPDATE users SET ref_milli = ref_milli + ?, ref_earned_milli = ref_earned_milli + ? WHERE id = ?').run(rm, rm, ref);
  }
}

export function checkWager(wager) {
  if (!Number.isInteger(wager) || wager < config.minBet || wager > config.maxBet)
    throw new Error(`wager must be between ${(config.minBet / config.unitsPerCoin).toFixed(2)} and ${(config.maxBet / config.unitsPerCoin).toFixed(2)} coins (2 decimals at most)`);
}

// One-shot games (coinflip, roulette): debit, play, credit, record, all atomically.
// play(user) -> { payout, result }; play.maxMultiplier = the most the bet can pay (checked against the
// reserve before anything happens, see reserve.js). The payout is paid in full, never cut down.
export function placeBet(db, userId, game, wager, play) {
  checkWager(wager);
  if (!(play.maxMultiplier > 0)) throw new Error(`${game}: no maximum multiplier declared`);
  return tx(db, () => {
    const u = userById(db, userId);
    assertCanPlay(u);
    if (u.balance < wager) throw new Error('insufficient balance');
    const promo = takeWager(db, u, wager, game);
    const most = payoutAt(wager, play.maxMultiplier);
    assertCovered(db, wager, wager - promo, most);
    const out = play(u);
    if (out.payout > most) throw new Error(`${game}: payout above its declared maximum`);
    const payout = out.payout;
    db.prepare('UPDATE users SET nonce = nonce + 1 WHERE id = ?').run(userId);
    credit(db, userId, payout, promoShare(payout, wager, promo), 'win', game);
    recordBet(db, u, game, wager, payout, out.result, u.nonce, hashSeed(u.server_seed), u.client_seed, promo);
    return { ...out, balance: u.balance - wager + payout, wager, payout, nonce: u.nonce };
  });
}

// Multi-step games (crash, mines, blackjack): take the wager and open a round.
// makeState(user, cover) -> initial state object (uses user's seeds + nonce). cover = the highest multiplier
// the reserve covers for this bet (0: none). The state must set maxMult, the most the round can pay out;
// that worst case is kept on the round as exposure until it settles.
export function openRound(db, userId, game, wager, makeState) {
  checkWager(wager);
  return tx(db, () => {
    const u = userById(db, userId);
    assertCanPlay(u);
    if (db.prepare("SELECT 1 FROM rounds WHERE user_id = ? AND game = ? AND status = 'open'").get(userId, game))
      throw new Error(`you already have a ${game} round in progress`);
    if (u.balance < wager) throw new Error('insufficient balance');
    const promo = takeWager(db, u, wager, game);
    const state = makeState(u, coveredMultiplier(db, wager, wager - promo, Infinity, 1));
    if (!(state.maxMult >= 1)) throw new Error(`${game}: no maximum multiplier set`);
    const most = payoutAt(wager, state.maxMult);
    assertCovered(db, wager, wager - promo, most);
    db.prepare('UPDATE users SET nonce = nonce + 1 WHERE id = ?').run(userId);
    const r = db.prepare(`INSERT INTO rounds (user_id,game,wager,state,status,created_ms,server_seed_hash,client_seed,nonce,promo,exposure)
                          VALUES (?,?,?,?, 'open', ?,?,?,?,?,?)`)
      .run(userId, game, wager, JSON.stringify(state), Date.now(), hashSeed(u.server_seed), u.client_seed, u.nonce, promo, paidPart(most, wager, promo));
    return { roundId: Number(r.lastInsertRowid), balance: u.balance - wager, nonce: u.nonce };
  });
}

// Raise the stake of an open round (blackjack double or split). The extra coins follow the same
// promo-first rule, and the round's promo part grows with them. newMost = the most the round can pay
// after the raise: refused (nothing changes) if the reserve can't cover the extra risk.
export function addToRound(db, r, extra, ref, newMost) {
  const u = userById(db, r.user_id);
  assertCanPlay(u);
  if (newMost > config.maxPayout) throw new ReserveError('that would let this hand win more than the maximum payout');
  const promo = takeWager(db, u, extra, ref);
  const wager = r.wager + extra, allPromo = r.promo + promo;
  const exposure = paidPart(newMost, wager, allPromo);
  const prev = db.prepare('SELECT exposure FROM rounds WHERE id = ?').get(r.id).exposure;
  // the extra worst case, measured like a new bet with the extra paid stake
  if (exposure > prev && exposure - prev > paidRoom(db, extra - promo))
    throw new ReserveError("the house can't cover that right now: hit or stand instead");
  db.prepare('UPDATE rounds SET wager = ?, promo = ?, exposure = ? WHERE id = ?').run(wager, allPromo, exposure, r.id);
  r.wager = wager; r.promo = allPromo;
}

export function getRound(db, roundId, userId = null) {
  const r = db.prepare('SELECT * FROM rounds WHERE id = ?').get(roundId);
  if (!r || (userId !== null && r.user_id !== userId)) throw new Error('round not found');
  return { ...r, state: JSON.parse(r.state) };
}

export function saveRoundState(db, roundId, state) {
  db.prepare('UPDATE rounds SET state = ? WHERE id = ?').run(JSON.stringify(state), roundId);
}

// Close a round: credit payout (may be 0), record the bet. Idempotent.
export function settleRound(db, roundId, payout, result, finalState) {
  return tx(db, () => {
    const r = getRound(db, roundId);
    if (r.status !== 'open') return { already: true };
    payout = Math.max(0, Math.floor(payout));
    const u = userById(db, r.user_id);
    credit(db, u.id, payout, promoShare(payout, r.wager, r.promo), 'win', r.game);
    db.prepare("UPDATE rounds SET status = 'settled', state = ?, exposure = 0 WHERE id = ?").run(JSON.stringify(finalState ?? r.state), roundId);
    recordBet(db, u, r.game, r.wager, payout, result, r.nonce, r.server_seed_hash, r.client_seed, r.promo);
    return { payout, balance: u.balance + payout };
  });
}

// ---------- rewards ----------

export function claimDaily(db, userId, now = Date.now()) {
  return tx(db, () => {
    const u = userById(db, userId);
    assertCanPlay(u);
    const s = stats(db, userId);
    // Depositors only: stops alt accounts farming free coins.
    if (s.deposited < config.minDepositUsd * config.unitsPerCoin)
      throw new Error('the daily reward unlocks after your first deposit');
    if (u.daily_claimed_ms && now - u.daily_claimed_ms < config.dailyCooldownMs)
      throw new Error('daily reward already claimed');
    const amount = tierFor(s.wagered).daily;
    db.prepare('UPDATE users SET daily_claimed_ms = ? WHERE id = ?').run(now, userId);
    credit(db, userId, amount, config.bonusesArePromo ? amount : 0, 'bonus', 'daily');
    return { amount, balance: u.balance + amount };
  });
}

export function claimRakeback(db, userId) {
  return tx(db, () => {
    const u = userById(db, userId);
    assertCanPlay(u);
    const coins = Math.floor(u.rakeback_milli / 1000);
    if (coins < 1) throw new Error('no rakeback to claim yet');
    // Rakeback is paid in real coins, but they must be wagered once before they can be tipped.
    db.prepare('UPDATE users SET rakeback_milli = rakeback_milli - ?, tip_lock = tip_lock + ? WHERE id = ?').run(coins * 1000, coins, userId);
    credit(db, userId, coins, 0, 'bonus', 'rakeback');
    return { amount: coins, balance: u.balance + coins };
  });
}

// ---------- settings, fairness ----------

export const STAT_CHOICES = ['wallet', 'wagered', 'profit', 'none'];

export function updateSettings(db, userId, s) {
  const u = userById(db, userId);
  const next = {
    show_stat: s.showStat ?? u.show_stat,
    private_wallet: s.privateWallet ?? !!u.private_wallet,
    private_wagered: s.privateWagered ?? !!u.private_wagered,
    private_profit: s.privateProfit ?? !!u.private_profit,
  };
  if (!STAT_CHOICES.includes(next.show_stat)) throw new Error('invalid stat');
  db.prepare('UPDATE users SET show_stat=?, private_wallet=?, private_wagered=?, private_profit=? WHERE id=?')
    .run(next.show_stat, next.private_wallet ? 1 : 0, next.private_wagered ? 1 : 0, next.private_profit ? 1 : 0, userId);
  return next;
}

// Reveal the current server seed (so past bets can be verified) and start a new one.
export function rotateSeed(db, userId, clientSeed = null) {
  return tx(db, () => {
    const u = userById(db, userId);
    if (db.prepare("SELECT 1 FROM rounds WHERE user_id = ? AND status = 'open'").get(userId))
      throw new Error('finish your open crash/mines round first');
    const cs = clientSeed && /^[\w-]{1,32}$/.test(clientSeed) ? clientSeed : newSeed().slice(0, 16);
    const fresh = newSeed();
    db.prepare('UPDATE users SET server_seed = ?, client_seed = ?, nonce = 0 WHERE id = ?').run(fresh, cs, userId);
    return { revealedServerSeed: u.server_seed, revealedHash: hashSeed(u.server_seed), oldClientSeed: u.client_seed,
             betsMade: u.nonce, newServerSeedHash: hashSeed(fresh), newClientSeed: cs };
  });
}
