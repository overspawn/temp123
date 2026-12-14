import { config } from './config.js';

// ETH/USD from the Chainlink aggregator on Ethereum mainnet, read with a plain eth_call.
// Prices are BigInt USD-per-ETH times 1e8 (the feed's own format). Anything doubtful throws, and
// the deposit watcher then waits instead of crediting coins at a bad price.

export const LATEST_ROUND_DATA = '0xfeaf968c'; // latestRoundData()

export function parseRoundData(raw, nowSec = Math.floor(Date.now() / 1000)) {
  const hex = String(raw ?? '').replace(/^0x/, '');
  if (hex.length < 5 * 64) throw new Error('price feed: unexpected response');
  const word = (i) => BigInt('0x' + hex.slice(i * 64, (i + 1) * 64));
  const roundId = word(0), answer = BigInt.asIntN(256, word(1)), updatedAt = Number(word(3)), answeredInRound = word(4);
  const { minUsd, maxUsd, maxAgeSec } = config.price;
  if (answer <= 0n) throw new Error('price feed: non-positive price');
  if (answer < BigInt(Math.round(minUsd * 1e8)) || answer > BigInt(Math.round(maxUsd * 1e8)))
    throw new Error(`price feed: ${Number(answer) / 1e8} is outside the allowed range`);
  if (answeredInRound < roundId) throw new Error('price feed: stale round');
  if (nowSec - updatedAt > maxAgeSec) throw new Error(`price feed: last update ${nowSec - updatedAt}s ago`);
  return answer;
}

let last = null; // { priceE8, at }

// Returns an async getPrice(): cached for config.price.cacheMs, throws if the feed is unusable.
export function makeChainlinkPrice(rpc, now = () => Date.now()) {
  return async () => {
    if (last && now() - last.at < config.price.cacheMs) return last.priceE8;
    const raw = await rpc('eth_call', [{ to: config.price.feed, data: LATEST_ROUND_DATA }, 'latest']);
    const priceE8 = parseRoundData(raw, Math.floor(now() / 1000));
    last = { priceE8, at: now() };
    return priceE8;
  };
}

// Last good price for display (never throws). null if there isn't a fresh one.
export function peekPrice(now = Date.now()) {
  return last && now - last.at < config.price.maxAgeSec * 1000 ? last.priceE8 : null;
}
export const resetPriceCache = () => { last = null; };
