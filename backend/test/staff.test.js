import { test } from 'node:test';
import assert from 'node:assert/strict';
import { openDb } from '../src/db.js';
import { config } from '../src/config.js';
import * as L from '../src/ledger.js';
import { resetStaff } from '../src/staff.js';
import { reserveState, reconcile } from '../src/reserve.js';
import { tip } from '../src/tips.js';

const STAFF = 'aaaaaaaa-0000-0000-0000-000000000001';
const withStaff = (fn) => { config.staff.add(STAFF); try { return fn(); } finally { config.staff.delete(STAFF); } };

test('staff reset: 500 staff coins, paid coins gone, reserve no longer counts them, books balance', () => withStaff(() => {
  const db = openDb();
  const s = L.getOrCreateUser(db, STAFF, 'Admin');
  L.tx(db, () => { L.credit(db, s.id, 20_000, 0, 'bonus', 'old'); L.credit(db, s.id, 5_000, 5_000, 'bonus', 'promo'); });
  db.prepare('UPDATE users SET rakeback_milli = 900000 WHERE id = ?').run(s.id);
  const before = reserveState(db).liabilities;
  assert.ok(reconcile(db).some((x) => /staff accounts hold/.test(x)));
  const [r] = resetStaff(db, config);
  assert.equal(r.paidRemoved, 20_000);
  const u = db.prepare('SELECT * FROM users WHERE id = ?').get(s.id);
  assert.equal(u.balance, config.staffBalance); assert.equal(u.promo_balance, config.staffBalance); assert.equal(u.rakeback_milli, 0);
  assert.equal(reserveState(db).liabilities, before - 20_000 - 900);
  assert.deepEqual(reconcile(db), []);
  resetStaff(db, config);                                           // again: still exactly 500
  assert.equal(db.prepare('SELECT balance FROM users WHERE id = ?').get(s.id).balance, config.staffBalance);
}));

test('staff reset refuses an account that deposited ETH', () => withStaff(() => {
  const db = openDb();
  const s = L.getOrCreateUser(db, STAFF, 'Admin');
  db.prepare("INSERT INTO ledger (user_id,kind,amount,ref) VALUES (?, 'deposit', 100, 'x')").run(s.id);
  db.prepare('UPDATE users SET balance = 100 WHERE id = ?').run(s.id);
  const [r] = resetStaff(db, config);
  assert.match(r.error, /deposited/);
  assert.equal(db.prepare('SELECT balance FROM users WHERE id = ?').get(s.id).balance, 100);
}));

test('staff earn nothing real: no rakeback, no referral earnings, no tips either way', () => withStaff(() => {
  const db = openDb();
  const s = L.getOrCreateUser(db, STAFF, 'Admin');
  const p = L.getOrCreateUser(db, 'player-1', 'Pat');
  db.prepare('UPDATE users SET referrer_id = ? WHERE id = ?').run(s.id, p.id);
  L.recordBet(db, s, 'dice', 100_000, 0, 'x', 0, 'h', 'c', 100_000);
  L.recordBet(db, p, 'dice', 100_000, 0, 'x', 0, 'h', 'c', 0);
  const row = (id) => db.prepare('SELECT * FROM users WHERE id = ?').get(id);
  assert.equal(row(s.id).rakeback_milli, 0);
  assert.equal(row(s.id).ref_milli, 0);
  assert.ok(row(p.id).rakeback_milli > 0);
  L.attest(db, s.id, config.termsVersion); L.attest(db, p.id, config.termsVersion);
  assert.throws(() => tip(db, p.id, 'Admin', 1000), /staff/);
  assert.throws(() => tip(db, s.id, 'Pat', 1000), /staff/);
}));

test('admins in the plugin config are staff; joining puts them back to 500, others are untouched', async () => {
  const { writeFileSync, mkdtempSync } = await import('node:fs');
  const { HANDLERS } = await import('../src/server.js');
  const { adminsFromYaml } = await import('../src/staffList.js');
  assert.deepEqual(adminsFromYaml('a: 1\nadmins:\n  - "AAA-1"\n  - bbb-2 # me\nother: x\n'), ['aaa-1', 'bbb-2']);
  assert.deepEqual(adminsFromYaml("admins: ['x-1', y-2]\n"), ['x-1', 'y-2']);
  assert.deepEqual(adminsFromYaml('admins: []\n'), []);
  const dir = mkdtempSync('/tmp/bbstaff-');
  const file = dir + '/config.yml';
  writeFileSync(file, 'admins:\n  - ' + STAFF + '\n');
  const old = config.staffConfigFile; config.staffConfigFile = file;
  try {
    const db = openDb();
    const s = L.getOrCreateUser(db, STAFF, 'Admin'), p = L.getOrCreateUser(db, 'player-2', 'Pat');
    L.tx(db, () => { L.credit(db, s.id, 900_000, 900_000, 'bonus', 'won'); L.credit(db, p.id, 7_000, 0, 'bonus', 'x'); });
    assert.equal(HANDLERS['POST /staff/join'](db, s).balance, config.staffBalance);
    assert.equal(db.prepare('SELECT balance FROM users WHERE id = ?').get(s.id).balance, config.staffBalance);
    assert.deepEqual(HANDLERS['POST /staff/join'](db, p), { staff: false });
    assert.equal(db.prepare('SELECT balance FROM users WHERE id = ?').get(p.id).balance, 7_000);
    writeFileSync(file, 'admins: []\n');                                  // no longer admin: no longer reset
    L.tx(db, () => L.credit(db, s.id, 100, 100, 'bonus', 'won'));
    assert.deepEqual(HANDLERS['POST /staff/join'](db, s), { staff: false });
    assert.deepEqual(reconcile(db), []);
  } finally { config.staffConfigFile = old; }
});
