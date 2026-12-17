// Donations to the server: a player burns some of their paid coins. Nothing is paid out to anyone; the coins
// are simply gone (the ETH behind them stays with the house, so house capital grows by the same amount).
//
//  1. The donation bot on Telegram (src/donatebot.js) asks how much, and issues a one-use code for that amount.
//  2. In game: /donate <code> <amount>. The plugin checks it (GET /donate/check), asks the player to confirm,
//     then POST /donate burns exactly that amount of paid coins and uses up the code, in one transaction.
//  3. The bot sees the used code and thanks the chat that asked for it.
//
// Paid coins only: promo coins can't be donated. Every burn is a 'donation' ledger row (negative, promo 0).
import { randomInt } from 'node:crypto';
import { config } from './config.js';
import { tx, assertCanPlay, paidBalance, isStaff } from './ledger.js';

const D = () => config.donations;
const coins = (u) => (u / config.unitsPerCoin).toLocaleString('en-US', { minimumFractionDigits: 2, maximumFractionDigits: 2 });

// 8 characters without look-alikes (no 0/O, 1/I/L): easy to read off a phone and type in game.
const ALPHABET = 'ABCDEFGHJKMNPQRSTUVWXYZ23456789';
export const CODE_RE = /^[A-HJKMNP-Z2-9]{8}$/;
const newCode = () => Array.from({ length: 8 }, () => ALPHABET[randomInt(ALPHABET.length)]).join('');
export const normalizeCode = (code) => String(code ?? '').trim().toUpperCase();

/** "5", "2.50", "$1,200.05" as units, or -1. At most 2 decimals; never rounds. */
export function parseCoins(text) {
  const t = String(text ?? '').trim().replace(/[$,\s]/g, '');
  const m = t.match(/^(\d{1,9})(?:\.(\d{1,2}))?$/);
  if (!m) return -1;
  return Number(m[1]) * config.unitsPerCoin + Number((m[2] ?? '').padEnd(2, '0')) * (config.unitsPerCoin / 100);
}

/** A new one-use code for `amount` units, for a Telegram chat. Replaces any unused code the chat still had. */
export function issueCode(db, chatId, amount, now = Date.now()) {
  if (!Number.isInteger(amount) || amount < D().min || amount > D().max)
    throw new Error(`you can donate between ${coins(D().min)} and ${coins(D().max)} coins at a time`);
  chatId = String(chatId ?? '');
  if (!chatId) throw new Error('chat id required');
  return tx(db, () => {
    db.prepare('DELETE FROM donation_codes WHERE chat_id = ? AND used_ms IS NULL').run(chatId);
    db.prepare('DELETE FROM donation_codes WHERE used_ms IS NULL AND expires_ms < ?').run(now - 86_400_000);   // tidy up
    let code;
    do code = newCode(); while (db.prepare('SELECT 1 FROM donation_codes WHERE code = ?').get(code));
    const expiresMs = now + D().codeTtlMs;
    db.prepare('INSERT INTO donation_codes (code, amount, chat_id, created_ms, expires_ms) VALUES (?,?,?,?,?)')
      .run(code, amount, chatId, now, expiresMs);
    return { code, amount, expiresMs };
  });
}

// Every rule a donation must pass. Reads only. Returns the player and the code row.
function validate(db, userId, code, amount, now) {
  if (!Number.isInteger(amount) || amount <= 0) throw new Error('the amount must be a number of coins with at most 2 decimals');
  code = normalizeCode(code);
  const u = db.prepare('SELECT * FROM users WHERE id = ?').get(userId);
  assertCanPlay(u);
  const row = CODE_RE.test(code) ? db.prepare('SELECT * FROM donation_codes WHERE code = ?').get(code) : null;
  if (!row) throw new Error('that donation code is not valid: get one from the donation bot on Telegram');
  if (row.used_ms) throw new Error('that donation code has already been used');
  if (row.expires_ms < now) throw new Error('that donation code has expired: ask the donation bot for a new one');
  if (row.amount !== amount) throw new Error(`that code is for ${coins(row.amount)} coins, not ${coins(amount)}`);
  if (isStaff(u)) throw new Error('staff accounts hold staff coins only: they cannot donate');
  const paid = paidBalance(u);
  if (paid < amount)
    throw new Error(u.balance >= amount
      ? `promo coins can't be donated: you have ${coins(paid)} paid coins`
      : `not enough coins: you have ${coins(paid)} paid coins`);
  return { u, row, paid };
}

/** Would this donation go through right now? Changes nothing. */
export function checkDonation(db, userId, code, amount, now = Date.now()) {
  const { paid } = validate(db, userId, code, amount, now);
  return { ok: true, amount, paid };
}

/** Burn `amount` paid coins with a one-use code. All or nothing: on any error nothing changes. */
export function donate(db, userId, code, amount, now = Date.now()) {
  return tx(db, () => {
    const { u, row, paid } = validate(db, userId, code, amount, now);
    // Paid coins only, so promo_balance stays as it is. tip_lock (rakeback still to be wagered before tipping)
    // can't be more than the paid coins left.
    db.prepare('UPDATE users SET balance = balance - ?, tip_lock = MIN(tip_lock, balance - promo_balance - ?) WHERE id = ?')
      .run(amount, amount, u.id);
    db.prepare("INSERT INTO ledger (user_id,kind,amount,ref,promo) VALUES (?, 'donation', ?, ?, 0)").run(u.id, -amount, 'donation:' + row.code);
    const used = db.prepare('UPDATE donation_codes SET used_ms = ?, user_id = ? WHERE code = ? AND used_ms IS NULL').run(now, u.id, row.code);
    if (used.changes !== 1) throw new Error('that donation code has already been used');
    return { ok: true, amount, balance: u.balance - amount, paid: paid - amount };
  });
}

/** Used codes whose thank-you hasn't been sent yet. */
export function pendingThanks(db) {
  return db.prepare(`SELECT c.code, c.amount, c.chat_id, u.name FROM donation_codes c JOIN users u ON u.id = c.user_id
                     WHERE c.used_ms IS NOT NULL AND c.notified_ms IS NULL ORDER BY c.used_ms`).all();
}

export function markThanked(db, code, now = Date.now()) {
  db.prepare('UPDATE donation_codes SET notified_ms = ? WHERE code = ?').run(now, code);
}
