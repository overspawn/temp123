// Central config. All money rules live here, server-side; the plugin never decides amounts.
const env = process.env;
const num = (k, d) => (env[k] !== undefined ? Number(env[k]) : d);

export const config = {
  port: num('PORT', 3000),
  // Listen on localhost only by default: only the Minecraft server on the same machine can call the API.
  host: env.HOST ?? '127.0.0.1',
  dbPath: env.DB_PATH ?? 'blockbet.db',
  pluginKey: env.PLUGIN_KEY ?? 'dev-only-change-me',
  // 1 ETH buys this many coins. Coins are NOT redeemable for anything.
  coinsPerEth: num('COINS_PER_ETH', 1_000_000),
  termsVersion: env.TERMS_VERSION ?? '2026-12-14',

  minBet: num('MIN_BET', 10),
  maxBet: num('MAX_BET', 100_000),
  // Largest single payout any game may make.
  maxPayout: num('MAX_PAYOUT', 10_000_000),

  // House edge per game. Roulette's edge comes from the single zero (1/37).
  edge: { coinflip: 0.04, roulette: 1 / 37, crash: 0.04, mines: 0.04, jackpot: 0.04, plinko: 0.04 },
  houseEdge: 0.04, // kept for older code paths (coinflip)

  crash: { growthPerSec: 0.06, maxMultiplier: 1000 },
  jackpot: { countdownSec: num('JACKPOT_COUNTDOWN', 30), refundAfterSec: num('JACKPOT_REFUND_AFTER', 300) },
  // Physical tables: betting window after the first bet, and how long an unanswered coinflip challenge waits.
  tables: { rouletteBetSec: num('TABLE_ROULETTE_BET_SEC', 15), crashBetSec: num('TABLE_CRASH_BET_SEC', 10), coinflipExpireSec: num('TABLE_COINFLIP_EXPIRE_SEC', 300) },

  // VIP tiers by total coins wagered. rakeback = share of the house edge returned on every bet.
  tiers: [
    { name: 'Bronze', minWagered: 0, rakeback: 0.05, daily: 100 },
    { name: 'Silver', minWagered: 250_000, rakeback: 0.075, daily: 250 },
    { name: 'Gold', minWagered: 2_500_000, rakeback: 0.10, daily: 1_000 },
    { name: 'Platinum', minWagered: 25_000_000, rakeback: 0.125, daily: 5_000 },
    { name: 'Diamond', minWagered: 250_000_000, rakeback: 0.15, daily: 25_000 },
  ],
  dailyCooldownMs: 24 * 60 * 60 * 1000,

  depositXpub: env.DEPOSIT_XPUB ?? '',
  rpcUrl: env.RPC_URL ?? '',
  // Minimum deposit. Smaller transfers are not lost: they add up and are credited once
  // their total reaches the minimum.
  minDepositWei: BigInt(env.MIN_DEPOSIT_WEI ?? '5000000000000000'), // 0.005 ETH
  // Below this a transfer is treated as spam and ignored entirely.
  dustWei: BigInt(env.DUST_WEI ?? '100000000000000'), // 0.0001 ETH
  lookbackBlocks: num('LOOKBACK_BLOCKS', 50_000),
  watcherStartBlock: env.WATCHER_START_BLOCK ? Number(env.WATCHER_START_BLOCK) : null,
  confirmations: num('CONFIRMATIONS', 12),

  backups: { dir: env.BACKUP_DIR ?? 'backups', everyHours: num('BACKUP_EVERY_HOURS', 6), keep: num('BACKUP_KEEP', 28) },
};
