// Central config. The coin rate is fixed server-side; clients never set it.
export const config = {
  port: Number(process.env.PORT ?? 3000),
  dbPath: process.env.DB_PATH ?? 'blockbet.db',
  // Shared secret the Minecraft plugin sends. Replace with real auth before launch.
  pluginKey: process.env.PLUGIN_KEY ?? 'dev-only-change-me',
  // 1 ETH buys this many coins. Coins are NOT redeemable for anything.
  coinsPerEth: Number(process.env.COINS_PER_ETH ?? 1_000_000),
  // Bump when the terms change; users must re-accept.
  termsVersion: process.env.TERMS_VERSION ?? '2026-12-14',
  minBet: 10,
  maxBet: 100_000,
  houseEdge: 0.04, // coinflip pays (2 * (1 - edge)) on a win
  // Account-level extended PUBLIC key (xpub) for m/44'/60'/0'/0. The server never holds a private key.
  depositXpub: process.env.DEPOSIT_XPUB ?? '',
  rpcUrl: process.env.RPC_URL ?? '',
  // Ignore dust below this many wei so spam can't create ledger noise.
  minDepositWei: BigInt(process.env.MIN_DEPOSIT_WEI ?? '1000000000000000'), // 0.001 ETH
  // How far back to look the first time an address is checked (~7 days of blocks).
  // Override with WATCHER_START_BLOCK to rescan from a specific block.
  lookbackBlocks: Number(process.env.LOOKBACK_BLOCKS ?? 50_000),
  watcherStartBlock: process.env.WATCHER_START_BLOCK ? Number(process.env.WATCHER_START_BLOCK) : null,
  confirmations: Number(process.env.CONFIRMATIONS ?? 12),
  // Backups: encrypted snapshots, enabled when BACKUP_PASSPHRASE is set. See docs/BACKUPS.md.
  backup: {
    passphrase: process.env.BACKUP_PASSPHRASE ?? '',
    outDir: process.env.BACKUP_DIR ?? 'backups',
    everyMin: Number(process.env.BACKUP_INTERVAL_MIN ?? 60),
    keep: Number(process.env.BACKUP_KEEP ?? 48),
    // Shell command that copies "$BACKUP_FILE" off this machine, e.g. rclone copy "$BACKUP_FILE" b2:blockbet
    uploadCmd: process.env.BACKUP_UPLOAD_CMD ?? '',
    // Comma-separated extra folders to include, e.g. the Minecraft server folder.
    extraPaths: (process.env.BACKUP_EXTRA_PATHS ?? '').split(',').map((x) => x.trim()).filter(Boolean),
    envPath: process.env.ENV_PATH ?? '.env',
  },
};
