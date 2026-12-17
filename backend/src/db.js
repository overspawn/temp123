import { DatabaseSync } from 'node:sqlite';
import { existsSync, statSync } from 'node:fs';
import { config } from './config.js';

// Scripts run as root (to read backend.env) must not leave root-owned database files behind: switch to the
// database file's owner (the blockbet user) before opening it.
function dropToOwner(path) {
  if (path === ':memory:' || typeof process.getuid !== 'function' || process.getuid() !== 0 || !existsSync(path)) return;
  const st = statSync(path);
  if (st.uid === 0) return;
  process.setgid(st.gid);
  process.setuid(st.uid);
}

export function openDb(path = ':memory:') {
  dropToOwner(path);
  const db = new DatabaseSync(path);
  db.exec(`
    PRAGMA journal_mode = WAL;
    PRAGMA foreign_keys = ON;

    CREATE TABLE IF NOT EXISTS users (
      id INTEGER PRIMARY KEY,
      mc_uuid TEXT NOT NULL UNIQUE,
      balance INTEGER NOT NULL DEFAULT 0 CHECK (balance >= 0),
      age_verified INTEGER NOT NULL DEFAULT 0,
      attested_at TEXT,
      locked_at TEXT,
      lock_reason TEXT,
      terms_version TEXT,
      deposit_address TEXT UNIQUE,
      server_seed TEXT NOT NULL,
      client_seed TEXT NOT NULL,
      nonce INTEGER NOT NULL DEFAULT 0
    );

    -- Append-only record of every balance change.
    --   deposit: verified on-chain ETH   bet/win: games   bonus: daily reward / rakeback
    --   refund: a jackpot nobody else joined   staff: scripts/staff.js resetting a staff account to its staff coins
    --   donation: paid coins a player burned with a one-use code from the donation bot (src/donate.js); always negative
    -- There is intentionally NO withdrawal, transfer or manual-adjustment kind (staff only ever touches the
    -- accounts listed in STAFF_UUIDS, and leaves them holding promo coins only).
    CREATE TABLE IF NOT EXISTS ledger (
      id INTEGER PRIMARY KEY,
      user_id INTEGER NOT NULL REFERENCES users(id),
      kind TEXT NOT NULL CHECK (kind IN ('deposit','bet','win','bonus','refund','tip','staff','donation')),
      amount INTEGER NOT NULL,
      ref TEXT,
      created_at TEXT NOT NULL DEFAULT (datetime('now')),
      -- part of amount that is promo coins (not paid for with ETH); always 0 for deposits and tips
      promo INTEGER NOT NULL DEFAULT 0
    );

    -- tx_hash UNIQUE makes crediting a deposit idempotent.
    CREATE TABLE IF NOT EXISTS deposits (
      tx_hash TEXT PRIMARY KEY,
      user_id INTEGER NOT NULL REFERENCES users(id),
      wei TEXT NOT NULL,
      coins INTEGER NOT NULL,
      created_at TEXT NOT NULL DEFAULT (datetime('now'))
    );

    -- Audit trail of every 18+/terms acceptance (self-attestation, no KYC).
    CREATE TABLE IF NOT EXISTS attestations (
      id INTEGER PRIMARY KEY,
      user_id INTEGER NOT NULL REFERENCES users(id),
      terms_version TEXT NOT NULL,
      created_at TEXT NOT NULL DEFAULT (datetime('now'))
    );

    -- Last block fully scanned by the deposit watcher.
    CREATE TABLE IF NOT EXISTS watcher_state (
      id INTEGER PRIMARY KEY CHECK (id = 1),
      last_block INTEGER NOT NULL
    );

    CREATE TABLE IF NOT EXISTS bets (
      id INTEGER PRIMARY KEY,
      user_id INTEGER NOT NULL REFERENCES users(id),
      game TEXT NOT NULL,
      wager INTEGER NOT NULL,
      payout INTEGER NOT NULL,
      server_seed_hash TEXT NOT NULL,
      client_seed TEXT NOT NULL,
      nonce INTEGER NOT NULL,
      result TEXT NOT NULL,
      created_at TEXT NOT NULL DEFAULT (datetime('now'))
    );

    -- Open multi-step games (crash, mines). The wager is already debited while open.
    CREATE TABLE IF NOT EXISTS rounds (
      id INTEGER PRIMARY KEY,
      user_id INTEGER NOT NULL REFERENCES users(id),
      game TEXT NOT NULL,
      wager INTEGER NOT NULL,
      state TEXT NOT NULL,
      status TEXT NOT NULL CHECK (status IN ('open','settled')),
      created_ms INTEGER NOT NULL,
      server_seed_hash TEXT NOT NULL,
      client_seed TEXT NOT NULL,
      nonce INTEGER NOT NULL
    );

    CREATE TABLE IF NOT EXISTS jackpot_rounds (
      id INTEGER PRIMARY KEY,
      status TEXT NOT NULL CHECK (status IN ('open','done','refunded')),
      server_seed TEXT NOT NULL,
      created_ms INTEGER NOT NULL,
      ends_ms INTEGER,
      pot INTEGER NOT NULL DEFAULT 0,
      winner_user_id INTEGER REFERENCES users(id),
      payout INTEGER,
      roll REAL,
      drawn_ms INTEGER
    );
    CREATE TABLE IF NOT EXISTS jackpot_entries (
      id INTEGER PRIMARY KEY,
      round_id INTEGER NOT NULL REFERENCES jackpot_rounds(id),
      user_id INTEGER NOT NULL REFERENCES users(id),
      amount INTEGER NOT NULL,
      created_ms INTEGER NOT NULL
    );

    CREATE TABLE IF NOT EXISTS crate_battles (
      id INTEGER PRIMARY KEY,
      creator_id INTEGER NOT NULL REFERENCES users(id),
      crate TEXT NOT NULL,
      seats INTEGER NOT NULL,
      rounds INTEGER NOT NULL,
      cost INTEGER NOT NULL,
      status TEXT NOT NULL CHECK (status IN ('open','done','refunded')),
      server_seed TEXT NOT NULL,
      created_ms INTEGER NOT NULL,
      done_ms INTEGER,
      exposure INTEGER NOT NULL DEFAULT 0,
      result TEXT
    );
    -- Live blackjack tables: a shared dealer hand and up to five seats per round (src/games/livebj.js).
    CREATE TABLE IF NOT EXISTS livebj_rounds (
      id INTEGER PRIMARY KEY,
      station TEXT NOT NULL,
      status TEXT NOT NULL CHECK (status IN ('betting','playing','done','refunded')),
      server_seed TEXT NOT NULL,
      created_ms INTEGER NOT NULL,
      closes_ms INTEGER,
      turn_ms INTEGER,
      state TEXT,
      exposure INTEGER NOT NULL DEFAULT 0,
      bj_mult REAL NOT NULL DEFAULT 2.2,
      result TEXT,
      done_ms INTEGER
    );
    CREATE TABLE IF NOT EXISTS livebj_seats (
      id INTEGER PRIMARY KEY,
      round_id INTEGER NOT NULL REFERENCES livebj_rounds(id),
      user_id INTEGER NOT NULL REFERENCES users(id),
      seat INTEGER NOT NULL,
      wager INTEGER NOT NULL,
      promo INTEGER NOT NULL DEFAULT 0,
      status TEXT NOT NULL CHECK (status IN ('open','settled')),
      payout INTEGER NOT NULL DEFAULT 0,
      UNIQUE (round_id, seat)
    );
    CREATE TABLE IF NOT EXISTS crate_battle_seats (
      battle_id INTEGER NOT NULL REFERENCES crate_battles(id),
      seat INTEGER NOT NULL,
      user_id INTEGER REFERENCES users(id),
      PRIMARY KEY (battle_id, seat)
    );

    -- Physical (in-world) tables: one shared round at a time per station.
    -- coinflip = player vs player challenge; roulette/crash = everyone nearby bets on the same round.
    CREATE TABLE IF NOT EXISTS table_rounds (
      id INTEGER PRIMARY KEY,
      game TEXT NOT NULL CHECK (game IN ('roulette','crash','coinflip','horses')),
      station TEXT NOT NULL,
      status TEXT NOT NULL CHECK (status IN ('betting','running','done','refunded')),
      server_seed TEXT NOT NULL,
      created_ms INTEGER NOT NULL,
      starts_ms INTEGER,
      result TEXT,
      done_ms INTEGER
    );
    CREATE TABLE IF NOT EXISTS table_bets (
      id INTEGER PRIMARY KEY,
      round_id INTEGER NOT NULL REFERENCES table_rounds(id),
      user_id INTEGER NOT NULL REFERENCES users(id),
      wager INTEGER NOT NULL,
      choice TEXT,
      auto REAL,
      cashout REAL,
      payout INTEGER,
      status TEXT NOT NULL CHECK (status IN ('open','settled','refunded')),
      created_ms INTEGER NOT NULL
    );
    CREATE INDEX IF NOT EXISTS table_rounds_live ON table_rounds(station, status);
    CREATE INDEX IF NOT EXISTS table_bets_round ON table_bets(round_id);

    -- Transfers below the minimum deposit, waiting until their total reaches it.
    CREATE TABLE IF NOT EXISTS small_deposits (
      key TEXT PRIMARY KEY,
      user_id INTEGER NOT NULL REFERENCES users(id),
      wei TEXT NOT NULL,
      batch TEXT,
      created_at TEXT NOT NULL DEFAULT (datetime('now'))
    );

    -- Free coins given on a TEST server only (scripts/testcoins.js). The backend refuses to start on a
    -- database that has any of these unless TEST_SERVER=1, so test coins can't reach the live server.
    CREATE TABLE IF NOT EXISTS test_grants (
      id INTEGER PRIMARY KEY,
      user_id INTEGER NOT NULL REFERENCES users(id),
      amount INTEGER NOT NULL,
      created_at TEXT NOT NULL DEFAULT (datetime('now'))
    );

    -- Promo coins given for advertising, development, giveaways... (scripts/promo.js, root only).
    CREATE TABLE IF NOT EXISTS promo_grants (
      id INTEGER PRIMARY KEY,
      user_id INTEGER NOT NULL REFERENCES users(id),
      amount INTEGER NOT NULL,
      reason TEXT NOT NULL,
      created_at TEXT NOT NULL DEFAULT (datetime('now'))
    );

    -- Weekly wager race: one row per paid-out week, one per prize.
    CREATE TABLE IF NOT EXISTS race_weeks (week_start INTEGER PRIMARY KEY, pool INTEGER NOT NULL, settled_ms INTEGER NOT NULL);
    CREATE TABLE IF NOT EXISTS race_payouts (
      week_start INTEGER NOT NULL, user_id INTEGER NOT NULL REFERENCES users(id), rank INTEGER NOT NULL,
      wagered INTEGER NOT NULL, prize INTEGER NOT NULL, PRIMARY KEY (week_start, rank));
    -- Chat rain drops (promo coins), at most one per interval.
    CREATE TABLE IF NOT EXISTS rain_drops (id INTEGER PRIMARY KEY, created_ms INTEGER NOT NULL, players INTEGER NOT NULL, each_amount INTEGER NOT NULL);

    -- Player-to-player tips (paid coins only).
    CREATE TABLE IF NOT EXISTS tips (
      id INTEGER PRIMARY KEY,
      from_user INTEGER NOT NULL REFERENCES users(id),
      to_user INTEGER NOT NULL REFERENCES users(id),
      amount INTEGER NOT NULL CHECK (amount > 0),
      created_ms INTEGER NOT NULL
    );
    CREATE INDEX IF NOT EXISTS tips_from ON tips(from_user, created_ms);

    -- One-use donation codes from the donation bot on Telegram (src/donate.js, src/donatebot.js). A code burns exactly
    -- its amount of paid coins, once, before it expires; nothing is paid out to anyone. chat_id: the Telegram chat that
    -- asked for the code and gets the thank-you. user_id/used_ms: who used it and when; notified_ms: thank-you sent.
    CREATE TABLE IF NOT EXISTS donation_codes (
      code TEXT PRIMARY KEY,
      amount INTEGER NOT NULL CHECK (amount > 0),
      chat_id TEXT NOT NULL,
      created_ms INTEGER NOT NULL,
      expires_ms INTEGER NOT NULL,
      used_ms INTEGER,
      user_id INTEGER REFERENCES users(id),
      notified_ms INTEGER
    );
    CREATE INDEX IF NOT EXISTS donation_codes_chat ON donation_codes(chat_id);

    -- House reserve: the owners' starting capital and any later adjustments (scripts/reserve.js).
    -- Append-only; key UNIQUE makes every entry apply exactly once. Deposits, balances and open bets
    -- are not copied here: src/reserve.js derives the rest from the ledger.
    CREATE TABLE IF NOT EXISTS reserve_events (
      id INTEGER PRIMARY KEY,
      key TEXT NOT NULL UNIQUE,
      kind TEXT NOT NULL CHECK (kind IN ('initial','adjust')),
      amount INTEGER NOT NULL,
      note TEXT NOT NULL,
      created_at TEXT NOT NULL DEFAULT (datetime('now'))
    );

    CREATE INDEX IF NOT EXISTS bets_user ON bets(user_id);
    CREATE INDEX IF NOT EXISTS bets_time ON bets(created_at);
    CREATE INDEX IF NOT EXISTS rounds_open ON rounds(status, game);
    CREATE INDEX IF NOT EXISTS jackpot_entries_round ON jackpot_entries(round_id);
  `);
  migrate(db);
  // First start: record the configured starting reserve (once; RESERVE_START changes later are ignored).
  if (config.reserve.start > 0)
    db.prepare("INSERT OR IGNORE INTO reserve_events (key, kind, amount, note) VALUES ('initial', 'initial', ?, 'RESERVE_START')").run(Math.floor(config.reserve.start));
  return db;
}

// Bring databases created by older versions up to date.
function migrate(db) {
  const have = new Set(db.prepare('PRAGMA table_info(users)').all().map((c) => c.name));
  const cols = [
    ['deposit_cursor', 'INTEGER'], ['last_balance', 'TEXT'], ['name', 'TEXT'],
    ['show_stat', "TEXT NOT NULL DEFAULT 'wagered'"],
    ['private_wallet', 'INTEGER NOT NULL DEFAULT 0'], ['private_wagered', 'INTEGER NOT NULL DEFAULT 0'],
    ['private_profit', 'INTEGER NOT NULL DEFAULT 0'],
    ['daily_claimed_ms', 'INTEGER'], ['rakeback_milli', 'INTEGER NOT NULL DEFAULT 0'],
    // Part of balance that is promo coins: never paid for with ETH, only playable against the house,
    // never tipped. Always 0 <= promo_balance <= balance.
    ['promo_balance', 'INTEGER NOT NULL DEFAULT 0 CHECK (promo_balance >= 0)'],
    // Paid coins that must be wagered before they can be tipped (claimed rakeback). Bets with paid
    // coins wear it down; it never makes coins promo, it only holds them back from /tip.
    ['tip_lock', 'INTEGER NOT NULL DEFAULT 0 CHECK (tip_lock >= 0)'],
    // Stake-style referrals: who referred this player, and what this player has earned from referrals.
    ['referrer_id', 'INTEGER REFERENCES users(id)'],
    ['ref_milli', 'INTEGER NOT NULL DEFAULT 0'], ['ref_earned_milli', 'INTEGER NOT NULL DEFAULT 0'],
  ];
  for (const [col, type] of cols) if (!have.has(col)) db.exec(`ALTER TABLE users ADD COLUMN ${col} ${type}`);

  // Worst-case payout (paid coins) an open crash/mines/blackjack round can still make: the reserve counts it as exposure.
  const rc = new Set(db.prepare('PRAGMA table_info(rounds)').all().map((c) => c.name));
  if (!rc.has('exposure')) db.exec('ALTER TABLE rounds ADD COLUMN exposure INTEGER NOT NULL DEFAULT 0');

  // Jackpot pots per station ('menu' = the /jackpot menu; physical stations each have their own pot).
  // Deposits remember the ETH/USD price they were credited at (8 decimals) for auditing.
  const dp = new Set(db.prepare('PRAGMA table_info(deposits)').all().map((c) => c.name));
  if (!dp.has('price_e8')) db.exec('ALTER TABLE deposits ADD COLUMN price_e8 TEXT');

  const jp = new Set(db.prepare('PRAGMA table_info(jackpot_rounds)').all().map((c) => c.name));
  const lb = new Set(db.prepare('PRAGMA table_info(livebj_rounds)').all().map((c) => c.name));
  if (!lb.has('bj_mult')) db.exec('ALTER TABLE livebj_rounds ADD COLUMN bj_mult REAL NOT NULL DEFAULT 2.2');
  if (!jp.has('station')) db.exec("ALTER TABLE jackpot_rounds ADD COLUMN station TEXT NOT NULL DEFAULT 'menu'");

  // Older ledgers lack the tip/staff/donation kinds and the promo column. SQLite cannot change a CHECK, so rebuild.
  const ledgerSql = db.prepare("SELECT sql FROM sqlite_master WHERE name = 'ledger'").get().sql;
  if (!ledgerSql.includes("'donation'")) {
    const hasPromo = ledgerSql.includes('promo');
    db.exec(`BEGIN;
      CREATE TABLE ledger_new (
        id INTEGER PRIMARY KEY,
        user_id INTEGER NOT NULL REFERENCES users(id),
        kind TEXT NOT NULL CHECK (kind IN ('deposit','bet','win','bonus','refund','tip','staff','donation')),
        amount INTEGER NOT NULL,
        ref TEXT,
        created_at TEXT NOT NULL DEFAULT (datetime('now')),
        promo INTEGER NOT NULL DEFAULT 0);
      INSERT INTO ledger_new SELECT id, user_id, kind, amount, ref, created_at, ${hasPromo ? 'promo' : '0'} FROM ledger;
      DROP TABLE ledger;
      ALTER TABLE ledger_new RENAME TO ledger;
      COMMIT;`);
  }
  // Older table_rounds only allowed roulette/crash/coinflip. Rebuild with horses allowed
  // (foreign keys off while swapping, since table_bets points at it).
  const trSql = db.prepare("SELECT sql FROM sqlite_master WHERE name = 'table_rounds'").get().sql;
  if (!trSql.includes("'horses'")) {
    db.exec('PRAGMA foreign_keys = OFF');
    db.exec(`BEGIN;
      CREATE TABLE table_rounds_new (
        id INTEGER PRIMARY KEY,
        game TEXT NOT NULL CHECK (game IN ('roulette','crash','coinflip','horses')),
        station TEXT NOT NULL,
        status TEXT NOT NULL CHECK (status IN ('betting','running','done','refunded')),
        server_seed TEXT NOT NULL,
        created_ms INTEGER NOT NULL,
        starts_ms INTEGER,
        result TEXT,
        done_ms INTEGER);
      INSERT INTO table_rounds_new SELECT id, game, station, status, server_seed, created_ms, starts_ms, result, done_ms FROM table_rounds;
      DROP TABLE table_rounds;
      ALTER TABLE table_rounds_new RENAME TO table_rounds;
      COMMIT;`);
    db.exec('PRAGMA foreign_keys = ON');
  }
  // The promo part of every open wager travels with it, so winnings stay promo in the same share.
  for (const t of ['rounds', 'table_bets', 'bets']) {
    const c = new Set(db.prepare(`PRAGMA table_info(${t})`).all().map((x) => x.name));
    if (!c.has('promo')) db.exec(`ALTER TABLE ${t} ADD COLUMN promo INTEGER NOT NULL DEFAULT 0`);
  }
}
