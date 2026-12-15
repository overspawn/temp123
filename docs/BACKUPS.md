# Backups

The backend backs itself up automatically once `BACKUP_PASSPHRASE` is set. Each backup is one
encrypted file containing a consistent snapshot of `blockbet.db`, your `.env`, and any extra folders
(e.g. the Minecraft server folder). The database holds balances, the ledger and every player's
fair-play seeds, so the file is encrypted (AES-256-GCM) and only the encrypted copy is kept.

## Setup (in `backend/.env`)

| Setting | Meaning | Default |
|---|---|---|
| `BACKUP_PASSPHRASE` | Turns backups on. **Store it in your password manager, not only on the server.** Without it a backup cannot be opened. | off |
| `BACKUP_UPLOAD_CMD` | Shell command that copies `"$BACKUP_FILE"` off the machine. | none |
| `BACKUP_INTERVAL_MIN` | Minutes between backups. | 60 |
| `BACKUP_KEEP` | Local copies to keep. | 48 |
| `BACKUP_DIR` | Local folder for backups. | `backups` |
| `BACKUP_EXTRA_PATHS` | Comma-separated folders to include (Minecraft server folder). Worlds can be big; lower the frequency or back those up separately if so. | none |

A backup that stays on the same server does not protect you from a host suspension. Set
`BACKUP_UPLOAD_CMD` to a **different provider**, for example:

```
BACKUP_UPLOAD_CMD=rclone copy "$BACKUP_FILE" b2:blockbet-backups
```

The server logs `backup ok` or `BACKUP FAILED` every cycle. Check the log after setup, and restore once
as a test before launch. `node --experimental-sqlite scripts/backup.js` takes one on demand.

## Restore on a new host

1. Install Node 22.5+, copy the repo, `npm ci` in `backend/`.
2. Download the newest `blockbet-*.tar.gz.enc` from your off-box storage.
3. `BACKUP_PASSPHRASE=... node scripts/restore.js blockbet-....tar.gz.enc ./restored`
4. Copy `restored/blockbet.db` and `restored/.env` into `backend/`. Extra folders are restored too.
5. Keep `DEPOSIT_XPUB` identical so addresses match. If the server was down more than ~7 days,
   set `WATCHER_START_BLOCK` to the block it stopped at so no deposit is missed.
6. Point the `blockbet.club` DNS at the new host and start the server.

Deposit wallets are not in the backup and do not need to be: addresses derive from the public
`DEPOSIT_XPUB`, and the seed stays offline with the owners.
