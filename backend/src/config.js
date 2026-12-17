// Central config. All money rules live here, server-side; the plugin never decides amounts.
import { readFileSync, existsSync } from 'node:fs';
const env = process.env;

// The backend service gets its settings from systemd (EnvironmentFile). The scripts in scripts/ are run by hand, so
// they read the same file here: /etc/blockbet/backend.env (or BLOCKBET_ENV_FILE). Variables already set win.
// The file is root-only, so run scripts as root; openDb then switches to the database's owner (src/db.js).
function loadEnvFile() {
  const file = env.BLOCKBET_ENV_FILE ?? '/etc/blockbet/backend.env';
  const script = /[\\/]scripts[\\/][^\\/]+\.js$/.test(process.argv[1] ?? '');
  if (!script || !existsSync(file)) return;               // only scripts/*.js run by hand; the service gets it from systemd
  let text;
  try { text = readFileSync(file, 'utf8'); } catch {
    console.error(`Can't read ${file}: run this as root (without sudo -u blockbet).`);
    process.exit(1);
  }
  for (const line of text.split('\n')) {
    const m = line.match(/^\s*([A-Za-z_][A-Za-z0-9_]*)\s*=(.*)$/);
    if (!m || env[m[1]] !== undefined) continue;
    let v = m[2].trim();
    if (v.length >= 2 && (v[0] === '"' || v[0] === "'") && v.at(-1) === v[0]) v = v.slice(1, -1);
    env[m[1]] = v;
  }
}
loadEnvFile();
const num = (k, d) => (env[k] !== undefined ? Number(env[k]) : d);

export const config = {
  port: num('PORT', 3000),
  // Listen on localhost only by default: only the Minecraft server on the same machine can call the API.
  host: env.HOST ?? '127.0.0.1',
  dbPath: env.DB_PATH ?? 'blockbet.db',
  pluginKey: env.PLUGIN_KEY ?? 'dev-only-change-me',
  // 1 coin = $1. A deposit is credited at the ETH/USD price (Chainlink) when it confirms.
  // Coins are NOT redeemable for anything.
  // Balances and bets are stored as whole numbers of 1/unitsPerCoin of a coin (default 0.01), so
  // every amount can have 2 decimals and the integer game math stays exact. The API speaks units.
  unitsPerCoin: num('UNITS_PER_COIN', 100),
  // TEST_SERVER=1 marks a test server: scripts/testcoins.js may give free coins, and the backend accepts a
  // database that has them. Never set it on the live server.
  testServer: env.TEST_SERVER === '1',
  // Staff accounts (Minecraft UUIDs, comma separated): advertising and testing. They only ever hold staff coins
  // (promo coins, which the reserve never counts): scripts/staff.js reset sets each to STAFF_BALANCE and removes
  // any paid coins, and they can't receive tips, rakeback, race prizes or referral earnings.
  staff: new Set((env.STAFF_UUIDS ?? '').split(',').map((s) => s.trim().toLowerCase()).filter(Boolean)),
  staffBalance: num('STAFF_BALANCE', 50_000),   // units: 500.00 coins
  // The plugin's config.yml: everyone in its "admins" list is staff too (src/staffList.js).
  staffConfigFile: env.MC_PLUGIN_CONFIG ?? '/opt/mc/plugins/BlockBet/config.yml',
  price: {
    // Chainlink ETH/USD aggregator on Ethereum mainnet (8 decimals).
    feed: env.CHAINLINK_ETH_USD ?? '0x5f4eC3Df9cbd43714FE2740f5E3616155c5b8419',
    cacheMs: num('PRICE_CACHE_MS', 60_000),
    // The feed updates at least hourly. Older than this and deposits wait instead of crediting.
    maxAgeSec: num('PRICE_MAX_AGE_SEC', 7_200),
    // Reject answers outside this range as a sanity check (USD per ETH).
    minUsd: num('PRICE_MIN_USD', 100),
    maxUsd: num('PRICE_MAX_USD', 100_000),
  },
  termsVersion: env.TERMS_VERSION ?? '2026-12-14',

  // Amounts below are in units (100 units = 1 coin = $1): 0.10 coins minimum bet, 1,000 coins maximum.
  minBet: num('MIN_BET', 10),
  maxBet: num('MAX_BET', 100_000),
  // Largest single payout any game may make. Bets that could pay more are refused before they are
  // taken (crash and mines state a lower top multiplier instead); a win is never cut down afterwards.
  maxPayout: num('MAX_PAYOUT', 10_000_000),

  // House reserve (src/reserve.js). RESERVE_START: the house's own starting capital in units, recorded once
  // the first time the database opens (later changes: scripts/reserve.js adjust). Paid-coin bets are only
  // accepted while the reserve covers them: one bet may risk at most betShare of the available capital,
  // one shared table round (roulette, crash, horses) at most roundShare, and available capital may never
  // drop below floor. Promo coins never touch the reserve.
  reserve: {
    start: num('RESERVE_START', 0),
    betShare: num('RESERVE_BET_SHARE', 0.02),
    roundShare: num('RESERVE_ROUND_SHARE', 0.05),
    floor: num('RESERVE_FLOOR', 0),
  },

  // Private, read-only Telegram bot for the owners (src/telegram.js). Off unless a token is set.
  // Alerts go to every admin id. Amounts in units.
  telegram: {
    token: env.TELEGRAM_BOT_TOKEN ?? '',
    admins: (env.TELEGRAM_ADMIN_IDS ?? '').split(',').map((s) => s.trim()).filter((s) => /^\d+$/.test(s)),
    // Optional staff group (or channel, alerts only) id, e.g. -1001234567890: the bot answers admins there and posts alerts there.
    staffChat: (env.TELEGRAM_STAFF_CHAT ?? '').trim(),
    lowReserve: num('ALERT_LOW_RESERVE', 500_000),           // available capital below 5,000 coins
    bigPayout: num('ALERT_BIG_PAYOUT', 100_000),             // one bet winning 1,000+ coins of paid money
    exposureShare: num('ALERT_EXPOSURE_SHARE', 0.25),        // open bets could take 25%+ of available capital
    repeatMs: num('ALERT_REPEAT_MIN', 60) * 60_000,
    // A player up this much paid money over 24h: 5% of capital, kept between 100 and 1,000 coins. Re-alerts when it doubles.
    winnerShare: num('ALERT_WINNER_SHARE', 0.05), winnerMin: num('ALERT_WINNER_MIN', 10_000), winnerCap: num('ALERT_WINNER_CAP', 100_000),
    // Lucky streak: 30+ paid bets in 24h returning 3x what was staked and up 100+ coins. Once a day per player.
    streakBets: num('ALERT_STREAK_BETS', 30), streakReturn: num('ALERT_STREAK_RETURN', 3), streakMin: num('ALERT_STREAK_MIN', 10_000),
  },

  // House edge per game. Roulette's edge comes from the single zero (1/37).
  edge: { coinflip: 0.04, roulette: 1 / 37, crash: 0.04, mines: 0.04, jackpot: 0.04, plinko: 0.04, blackjack: 0.02, dice: 0.04, limbo: 0.04, slots: 0.04, keno: 0.04, horses: 0.04, crates: 0.04 },  // blackjack: 6:5, H17, rules-based
  houseEdge: 0.04, // kept for older code paths (coinflip)

  crash: { growthPerSec: 0.06, maxMultiplier: 1000 },
  limbo: { max: 1000 },
  // Weekly wager race: this share of the week's paid-coin wagering, split between the top 10.
  race: { poolShare: num('RACE_POOL_SHARE', 0.005), split: [0.40, 0.20, 0.12, 0.08, 0.06, 0.05, 0.04, 0.03, 0.01, 0.01] },
  // Referrers earn this share of the house edge on their referred players' paid wagers.
  referral: { share: num('REFERRAL_SHARE', 0.10) },
  // Chat rain: promo coins (units) split between recent chatters, at most once per interval.
  rain: { amount: num('RAIN_AMOUNT', 1000), everyMs: num('RAIN_EVERY_MIN', 30) * 60_000, chatWindowMs: 10 * 60_000 },
  crates: { battleTimeoutSec: num('CRATE_BATTLE_TIMEOUT', 600) },
  jackpot: { countdownSec: num('JACKPOT_COUNTDOWN', 30), refundAfterSec: num('JACKPOT_REFUND_AFTER', 300) },
  // Physical tables: betting window after the first bet, and how long an unanswered coinflip challenge waits.
  tables: { rouletteBetSec: num('TABLE_ROULETTE_BET_SEC', 15), crashBetSec: num('TABLE_CRASH_BET_SEC', 10), coinflipExpireSec: num('TABLE_COINFLIP_EXPIRE_SEC', 300),
    horsesBetSec: num('TABLE_HORSES_BET_SEC', 30), horsesRaceSec: num('TABLE_HORSES_RACE_SEC', 16) },

  // Live blackjack tables (dealer + up to 5 seats): betting window after the first bet, and each seat's time to act.
  liveBlackjack: { betSec: num('LIVEBJ_BET_SEC', 15), turnSec: num('LIVEBJ_TURN_SEC', 20) },

  // VIP tiers by total coins wagered. rakeback = share of the house edge returned on every bet.
  tiers: [
    { name: 'Bronze', minWagered: 0, rakeback: 0.05, daily: 100 },
    { name: 'Silver', minWagered: 250_000, rakeback: 0.075, daily: 250 },
    { name: 'Gold', minWagered: 2_500_000, rakeback: 0.10, daily: 1_000 },
    { name: 'Platinum', minWagered: 25_000_000, rakeback: 0.125, daily: 5_000 },
    { name: 'Diamond', minWagered: 250_000_000, rakeback: 0.15, daily: 25_000 },
  ],
  dailyCooldownMs: 24 * 60 * 60 * 1000,
  // The daily reward is free coins, so it pays promo coins: house games only, never tipped.
  // (Rakeback pays real coins that must be wagered once before they can be tipped: see claimRakeback.)
  bonusesArePromo: env.BONUSES_ARE_PROMO !== '0',
  // Promo coins given by hand (scripts/promo.js): largest single grant, in units.
  promo: { maxGrant: num('PROMO_MAX_GRANT', 1_000_000) },
  // Tips between players: paid coins only. Amounts in units.
  tips: {
    enabled: env.TIPS_ENABLED !== '0',
    min: num('TIP_MIN', 100),                              // 1 coin
    dailyMax: num('TIP_DAILY_MAX', 100_000),               // 1,000 coins per sender per 24 h
    minAccountAgeMs: num('TIP_MIN_ACCOUNT_AGE_H', 24) * 3_600_000,  // since accepting the terms
  },
  // Donations to the server (src/donate.js). The donation bot on Telegram (DONATE_BOT_TOKEN, a different bot from
  // TELEGRAM_BOT_TOKEN; off unless set) hands out one-use codes; /donate <code> <amount> in game burns that many
  // paid coins. Donated coins are gone: nothing is paid out. Amounts in units, per code.
  donations: {
    botToken: env.DONATE_BOT_TOKEN ?? '',
    min: num('DONATE_MIN', 100),                           // 1 coin
    max: num('DONATE_MAX', 1_000_000),                     // 10,000 coins
    codeTtlMs: num('DONATE_CODE_TTL_MIN', 30) * 60_000,
  },

  depositXpub: env.DEPOSIT_XPUB ?? '',
  rpcUrl: env.RPC_URL ?? '',
  // Minimum deposit in USD. Smaller transfers are not lost: they add up and are credited once
  // their total value reaches the minimum.
  minDepositUsd: num('MIN_DEPOSIT_USD', 10),
  // Below this a transfer is treated as spam and ignored entirely.
  dustWei: BigInt(env.DUST_WEI ?? '100000000000000'), // 0.0001 ETH
  lookbackBlocks: num('LOOKBACK_BLOCKS', 50_000),
  watcherStartBlock: env.WATCHER_START_BLOCK ? Number(env.WATCHER_START_BLOCK) : null,
  confirmations: num('CONFIRMATIONS', 12),

  // Backups. With BACKUP_PASSPHRASE set: encrypted bundles (db + .env + extra folders) that
  // BACKUP_UPLOAD_CMD copies off the machine (docs/BACKUPS.md). Without it: plain local db snapshots only.
  backup: {
    passphrase: env.BACKUP_PASSPHRASE ?? '',
    outDir: env.BACKUP_DIR ?? 'backups',
    everyMin: num('BACKUP_INTERVAL_MIN', 60),
    keep: num('BACKUP_KEEP', 48),
    // Shell command that copies "$BACKUP_FILE" off this machine, e.g. rclone copy "$BACKUP_FILE" b2:blockbet
    uploadCmd: env.BACKUP_UPLOAD_CMD ?? '',
    // Comma-separated extra folders to include, e.g. the Minecraft server folder.
    extraPaths: (env.BACKUP_EXTRA_PATHS ?? '').split(',').map((x) => x.trim()).filter(Boolean),
    envPath: env.ENV_PATH ?? '.env',
  },
};
