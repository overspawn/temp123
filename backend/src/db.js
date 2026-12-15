import { DatabaseSync } from 'node:sqlite';

export function openDb(path = ':memory:') {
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
    --   refund: a jackpot nobody else joined
    -- There is intentionally NO withdrawal, transfer or manual-adjustment kind.
    CREATE TABLE IF NOT EXISTS ledger (
      id INTEGER PRIMARY KEY,
      user_id INTEGER NOT NULL REFERENCES users(id),
      kind TEXT NOT NULL CHECK (kind IN ('deposit','bet','win','bonus','refund')),
      amount INTEGER NOT NULL,
      ref TEXT,
      created_at TEXT NOT NULL DEFAULT (datetime('now'))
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

    -- Physical (in-world) tables: one shared round at a time per station.
    -- coinflip = player vs player challenge; roulette/crash = everyone nearby bets on the same round.
    CREATE TABLE IF NOT EXISTS table_rounds (
      id INTEGER PRIMARY KEY,
      game TEXT NOT NULL CHECK (game IN ('roulette','crash','coinflip')),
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

    CREATE INDEX IF NOT EXISTS bets_user ON bets(user_id);
    CREATE INDEX IF NOT EXISTS bets_time ON bets(created_at);
    CREATE INDEX IF NOT EXISTS rounds_open ON rounds(status, game);
    CREATE INDEX IF NOT EXISTS jackpot_entries_round ON jackpot_entries(round_id);
  `);
  migrate(db);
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
  ];
  for (const [col, type] of cols) if (!have.has(col)) db.exec(`ALTER TABLE users ADD COLUMN ${col} ${type}`);

  // Jackpot pots per station ('menu' = the /jackpot menu; physical stations each have their own pot).
  // Deposits remember the ETH/USD price they were credited at (8 decimals) for auditing.
  const dp = new Set(db.prepare('PRAGMA table_info(deposits)').all().map((c) => c.name));
  if (!dp.has('price_e8')) db.exec('ALTER TABLE deposits ADD COLUMN price_e8 TEXT');

  const jp = new Set(db.prepare('PRAGMA table_info(jackpot_rounds)').all().map((c) => c.name));
  if (!jp.has('station')) db.exec("ALTER TABLE jackpot_rounds ADD COLUMN station TEXT NOT NULL DEFAULT 'menu'");

  // Older ledgers only allowed deposit/bet/win. SQLite cannot change a CHECK, so rebuild.
  const ledgerSql = db.prepare("SELECT sql FROM sqlite_master WHERE name = 'ledger'").get().sql;
  if (!ledgerSql.includes("'bonus'")) {
    db.exec(`BEGIN;
      CREATE TABLE ledger_new (
        id INTEGER PRIMARY KEY,
        user_id INTEGER NOT NULL REFERENCES users(id),
        kind TEXT NOT NULL CHECK (kind IN ('deposit','bet','win','bonus','refund')),
        amount INTEGER NOT NULL,
        ref TEXT,
        created_at TEXT NOT NULL DEFAULT (datetime('now')));
      INSERT INTO ledger_new SELECT id, user_id, kind, amount, ref, created_at FROM ledger;
      DROP TABLE ledger;
      ALTER TABLE ledger_new RENAME TO ledger;
      COMMIT;`);
  }
}
