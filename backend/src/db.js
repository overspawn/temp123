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

    -- Append-only record of every balance change. kind is deposit | bet | win.
    -- There is intentionally NO withdrawal or transfer kind.
    CREATE TABLE IF NOT EXISTS ledger (
      id INTEGER PRIMARY KEY,
      user_id INTEGER NOT NULL REFERENCES users(id),
      kind TEXT NOT NULL CHECK (kind IN ('deposit','bet','win')),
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
  `);
  // Add columns to databases created by older versions.
  const have = new Set(db.prepare('PRAGMA table_info(users)').all().map((c) => c.name));
  for (const [col, type] of [['deposit_cursor', 'INTEGER'], ['last_balance', 'TEXT']])
    if (!have.has(col)) db.exec(`ALTER TABLE users ADD COLUMN ${col} ${type}`);
  return db;
}
