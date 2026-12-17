import { test } from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { DatabaseSync } from 'node:sqlite';
import { openDb } from '../src/db.js';
import { config } from '../src/config.js';
import * as L from '../src/ledger.js';
import * as R from '../src/reserve.js';
import { createApp } from '../src/server.js';
import { grantPromo } from '../src/promo.js';
import { issueCode, donate, checkDonation, parseCoins, pendingThanks, CODE_RE } from '../src/donate.js';
import { donateBotReply, sendThanks } from '../src/donatebot.js';

const PRICE = 10_000n * 10n ** 8n;   // deposit(units) = units * 1e12 wei
function player(db, name, paid = 0) {
  const u = L.getOrCreateUser(db, 'uuid-' + name, name);
  L.attest(db, u.id, config.termsVersion);
  if (paid) L.creditDeposit(db, u.id, 'dep-' + name, BigInt(paid) * 10n ** 12n, PRICE);
  return u;
}
const get = (db, u) => db.prepare('SELECT * FROM users WHERE id = ?').get(u.id);
const ledgerOf = (db, u) => db.prepare('SELECT kind, amount, ref, promo FROM ledger WHERE user_id = ? ORDER BY id').all(u.id).map((r) => ({ ...r }));
const CHAT = 4242;
// The exact state of everything a donation could touch.
const snapshot = (db) => JSON.stringify([db.prepare('SELECT * FROM users').all(), db.prepare('SELECT * FROM ledger').all(),
  db.prepare('SELECT * FROM donation_codes').all()]);

test('a donation burns exactly the paid coins on the code, once; books still balance; the house keeps the ETH', () => {
  const db = openDb();
  const p = player(db, 'Pat', 10_000);                         // 100 paid coins
  const before = R.reserveState(db);
  const { code } = issueCode(db, CHAT, 2_550);
  assert.match(code, CODE_RE);
  const r = donate(db, p.id, code, 2_550);
  assert.deepEqual(r, { ok: true, amount: 2_550, balance: 7_450, paid: 7_450 });
  assert.equal(get(db, p).balance, 7_450);
  assert.deepEqual(ledgerOf(db, p).at(-1), { kind: 'donation', amount: -2_550, ref: 'donation:' + code, promo: 0 });
  assert.deepEqual(R.reconcile(db), []);
  const after = R.reserveState(db);
  assert.equal(after.total, before.total);                       // no money left the house
  assert.equal(after.liabilities, before.liabilities - 2_550);   // the burned coins are no longer owed
  assert.equal(after.houseCapital, before.houseCapital + 2_550);

  // the same code again (a repeated confirm, a second player, a retry): refused, nothing changes
  const q = player(db, 'Quinn', 10_000);
  const s = snapshot(db);
  assert.throws(() => donate(db, p.id, code, 2_550), /already been used/);
  assert.throws(() => donate(db, q.id, code, 2_550), /already been used/);
  assert.throws(() => checkDonation(db, p.id, code, 2_550), /already been used/);
  assert.equal(snapshot(db), s);
});

test('paid coins only: promo coins are never donated and promo_balance never changes', () => {
  const db = openDb();
  const promoOnly = player(db, 'Promo');
  grantPromo(db, config, promoOnly.mc_uuid, 'Promo', 5_000, 'advertisement');
  const c1 = issueCode(db, CHAT, 1_000).code;
  let s = snapshot(db);
  assert.throws(() => donate(db, promoOnly.id, c1, 1_000), /promo coins can't be donated: you have 0\.00 paid coins/);
  assert.equal(snapshot(db), s);

  const mixed = player(db, 'Mixed', 3_000);                    // 30 paid + 50 promo
  grantPromo(db, config, mixed.mc_uuid, 'Mixed', 5_000, 'advertisement');
  const c2 = issueCode(db, CHAT + 1, 4_000).code;
  s = snapshot(db);
  assert.throws(() => donate(db, mixed.id, c2, 4_000), /promo coins can't be donated: you have 30\.00 paid coins/);
  assert.equal(snapshot(db), s);
  const c3 = issueCode(db, CHAT + 1, 3_000).code;              // all of the paid coins is fine
  donate(db, mixed.id, c3, 3_000);
  const m = get(db, mixed);
  assert.equal(m.balance, 5_000); assert.equal(m.promo_balance, 5_000);
  assert.deepEqual(R.reconcile(db), []);
});

test('short of coins, wrong amount, expired, unknown or replaced codes: refused before anything changes', () => {
  const db = openDb();
  const p = player(db, 'Pat', 1_000);
  const t0 = 1_000_000;
  const big = issueCode(db, CHAT, 1_001, t0).code;
  const s = snapshot(db);
  assert.throws(() => donate(db, p.id, big, 1_001, t0), /not enough coins: you have 10\.00 paid coins/);
  assert.throws(() => donate(db, p.id, big, 1_000, t0), /that code is for 10\.01 coins, not 10\.00/);
  assert.throws(() => donate(db, p.id, big, 1_001, t0 + config.donations.codeTtlMs + 1), /expired/);
  assert.throws(() => donate(db, p.id, 'ZZZZZZZZ', 1_001, t0), /not valid/);
  assert.throws(() => donate(db, p.id, "x' OR 1=1 --", 1_001, t0), /not valid/);
  for (const bad of [0, -5, 1.5, NaN, '1000', null]) assert.throws(() => donate(db, p.id, big, bad, t0), /amount must be/);
  assert.equal(snapshot(db), s);
  // asking the bot again replaces the chat's unused code
  const small = issueCode(db, CHAT, 500, t0).code;
  assert.throws(() => donate(db, p.id, big, 1_001, t0), /not valid/);
  assert.deepEqual(checkDonation(db, p.id, small.toLowerCase(), 500, t0), { ok: true, amount: 500, paid: 1_000 });   // typed in lower case is fine
  donate(db, p.id, ` ${small.toLowerCase()} `, 500, t0);
  assert.equal(get(db, p).balance, 500);
});

test('locked, unattested and staff accounts cannot donate', () => {
  const db = openDb();
  const locked = player(db, 'Locked', 1_000);
  L.lockAccount(db, locked.id, 'self_exclude');
  const code = issueCode(db, CHAT, 500).code;
  assert.throws(() => donate(db, locked.id, code, 500), /permanently locked/);
  const fresh = L.getOrCreateUser(db, 'uuid-new', 'New');
  assert.throws(() => donate(db, fresh.id, code, 500), /18\+|terms/);
  const STAFF = 'aaaaaaaa-0000-0000-0000-00000000d0d0';
  config.staff.add(STAFF);
  try {
    const st = L.getOrCreateUser(db, STAFF, 'Staff');
    L.attest(db, st.id, config.termsVersion);
    L.tx(db, () => L.credit(db, st.id, 1_000, 0, 'bonus', 'test'));
    assert.throws(() => donate(db, st.id, code, 500), /staff accounts/);
  } finally { config.staff.delete(STAFF); }
  assert.equal(get(db, locked).balance, 1_000);
});

test('claimed rakeback (tip lock) can be donated; the lock never exceeds the paid coins left', () => {
  const db = openDb();
  const p = player(db, 'Pat', 1_000);
  db.prepare('UPDATE users SET tip_lock = 600 WHERE id = ?').run(p.id);
  donate(db, p.id, issueCode(db, CHAT, 300).code, 300);
  assert.equal(get(db, p).tip_lock, 600);                        // 700 paid left, still 600 locked
  donate(db, p.id, issueCode(db, CHAT, 500).code, 500);
  assert.equal(get(db, p).tip_lock, 200);                        // 200 paid left: all of it locked
  assert.equal(L.tippable(get(db, p)), 0);
});

test('codes: amount limits, 8 unambiguous characters, one open code per chat', () => {
  const db = openDb();
  assert.throws(() => issueCode(db, CHAT, config.donations.min - 1), /between/);
  assert.throws(() => issueCode(db, CHAT, config.donations.max + 1), /between/);
  assert.throws(() => issueCode(db, CHAT, 1.5), /between/);
  const seen = new Set();
  for (let i = 0; i < 200; i++) { const c = issueCode(db, 'chat' + i, 100).code; assert.match(c, CODE_RE); assert.doesNotMatch(c, /[01ILO]/); seen.add(c); }
  assert.equal(seen.size, 200);
  issueCode(db, CHAT, 100); issueCode(db, CHAT, 200);
  assert.equal(db.prepare('SELECT COUNT(*) n FROM donation_codes WHERE chat_id = ?').get(String(CHAT)).n, 1);
  assert.equal(parseCoins('5'), 500); assert.equal(parseCoins('2.5'), 250); assert.equal(parseCoins('$1,200.05'), 120_005);
  for (const bad of ['1.234', '-5', 'abc', '', '1e3']) assert.equal(parseCoins(bad), -1, bad);
});

test('HTTP: check changes nothing, POST /donate burns, both need the plugin key and act for the calling player only', async () => {
  const db = openDb();
  const p = player(db, 'Pat', 5_000);
  const code = issueCode(db, CHAT, 1_234).code;
  const srv = createApp(db).listen(0);
  try {
    const base = `http://127.0.0.1:${srv.address().port}`;
    const h = { 'x-plugin-key': config.pluginKey, 'content-type': 'application/json' };
    const body = JSON.stringify({ code, amount: 1_234 });
    assert.equal((await fetch(`${base}/donate?uuid=${p.mc_uuid}`, { method: 'POST', headers: { 'content-type': 'application/json' }, body })).status, 401);
    const s = snapshot(db);
    const chk = await fetch(`${base}/donate/check?uuid=${p.mc_uuid}&code=${code}&amount=1234`, { headers: h });
    assert.equal(chk.status, 200); assert.deepEqual(await chk.json(), { ok: true, amount: 1_234, paid: 5_000 });
    assert.equal(snapshot(db), s);
    const bad = await fetch(`${base}/donate/check?uuid=${p.mc_uuid}&code=${code}&amount=1000`, { headers: h });
    assert.equal(bad.status, 400); assert.match((await bad.json()).error, /that code is for 12\.34 coins/);
    const ok = await fetch(`${base}/donate?uuid=${p.mc_uuid}&name=Pat`, { method: 'POST', headers: h, body });
    assert.equal(ok.status, 200); assert.equal((await ok.json()).balance, 3_766);
    const again = await fetch(`${base}/donate?uuid=${p.mc_uuid}&name=Pat`, { method: 'POST', headers: h, body });
    assert.equal(again.status, 400); assert.match((await again.json()).error, /already been used/);
    assert.equal(get(db, p).balance, 3_766);
  } finally { srv.close(); srv.closeAllConnections?.(); }
});

test('donation bot: private chats only, gives a code for the amount, explains the rules', () => {
  const db = openDb();
  const msg = (text, type = 'private') => ({ text, chat: { id: CHAT, type }, from: { id: CHAT } });
  assert.equal(donateBotReply(db, msg('5', 'group')), null);
  assert.equal(donateBotReply(db, msg('/donate 5', 'supergroup')), null);
  for (const t of ['/start', '/help', '/donate']) assert.match(donateBotReply(db, msg(t)), /burned.*can't be returned/s);
  const r = donateBotReply(db, msg('2.50'));
  const [, code, amount] = r.match(/<code>\/donate ([A-Z0-9]{8}) ([\d.]+)<\/code>/);
  assert.equal(amount, '2.50');
  assert.equal(db.prepare('SELECT amount FROM donation_codes WHERE code = ?').get(code).amount, 250);
  assert.match(donateBotReply(db, msg('/donate@BlockBetDonateBot 1200')), /<code>\/donate [A-Z0-9]{8} 1200\.00<\/code>/);
  assert.match(donateBotReply(db, msg('lots')), /Send an amount/);
  assert.match(donateBotReply(db, msg('0.50')), /between 1\.00 and 10,000\.00/);
  assert.match(donateBotReply(db, msg('20000')), /between/);
});

test('thank-yous: sent once per donation to the chat that asked; retried after a network error', async () => {
  const db = openDb();
  const p = player(db, 'Pat<b>', 5_000);
  const code = issueCode(db, CHAT, 500).code;
  donate(db, p.id, code, 500);
  const quiet = { error() {}, warn() {} };
  // network error: kept for later
  await sendThanks(db, async () => { throw new Error('offline'); }, quiet);
  assert.equal(pendingThanks(db).length, 1);
  const sent = [];
  await sendThanks(db, async (chat, text) => sent.push([chat, text]), quiet);
  assert.deepEqual(sent, [[String(CHAT), 'Thank you! <b>Pat&lt;b&gt;</b> donated <b>5.00</b> coins to BlockBet.']]);
  await sendThanks(db, async (chat, text) => sent.push([chat, text]), quiet);
  assert.equal(sent.length, 1);
  // the chat blocked the bot: given up on, not retried forever
  donate(db, p.id, issueCode(db, CHAT, 100).code, 100);
  await sendThanks(db, async () => { throw Object.assign(new Error('blocked'), { permanent: true }); }, quiet);
  assert.equal(pendingThanks(db).length, 0);
});

test('an existing database gets the donation ledger kind; old rows and promo parts are kept', () => {
  const dir = mkdtempSync(join(tmpdir(), 'bb-donate-mig-'));
  try {
    const path = join(dir, 'live.db');
    openDb(path).close();
    // make the ledger look like the version before donations
    const old = new DatabaseSync(path);
    old.exec(`INSERT INTO users (mc_uuid, balance, promo_balance, server_seed, client_seed) VALUES ('old', 1500, 500, 's', 'c');
      DROP TABLE ledger;
      CREATE TABLE ledger (id INTEGER PRIMARY KEY, user_id INTEGER NOT NULL REFERENCES users(id),
        kind TEXT NOT NULL CHECK (kind IN ('deposit','bet','win','bonus','refund','tip','staff')), amount INTEGER NOT NULL, ref TEXT,
        created_at TEXT NOT NULL DEFAULT (datetime('now')), promo INTEGER NOT NULL DEFAULT 0);
      INSERT INTO ledger (user_id, kind, amount, ref, promo) VALUES (1, 'deposit', 1000, 'd', 0), (1, 'bonus', 500, 'p', 500);`);
    assert.throws(() => old.prepare("INSERT INTO ledger (user_id, kind, amount) VALUES (1, 'donation', -1)").run());
    old.close();
    const db = openDb(path);
    assert.deepEqual(db.prepare('SELECT kind, amount, promo FROM ledger ORDER BY id').all().map((r) => ({ ...r })),
      [{ kind: 'deposit', amount: 1000, promo: 0 }, { kind: 'bonus', amount: 500, promo: 500 }]);
    db.prepare("INSERT INTO ledger (user_id, kind, amount) VALUES (1, 'donation', -1)").run();
    assert.throws(() => db.prepare("INSERT INTO ledger (user_id, kind, amount) VALUES (1, 'withdrawal', -1)").run());
    db.close();
  } finally { rmSync(dir, { recursive: true, force: true }); }
});
