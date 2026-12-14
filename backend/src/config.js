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
  confirmations: Number(process.env.CONFIRMATIONS ?? 12),
};
