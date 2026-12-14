import { createHash, createHmac, randomBytes } from 'node:crypto';

export const newSeed = () => randomBytes(32).toString('hex');
export const hashSeed = (seed) => createHash('sha256').update(seed).digest('hex');

// Deterministic float in [0,1) from (serverSeed, clientSeed, nonce).
// Players get hashSeed(serverSeed) up front, and the seed itself when rotated,
// so they can recompute every past result.
export function roll(serverSeed, clientSeed, nonce) {
  const h = createHmac('sha256', serverSeed).update(`${clientSeed}:${nonce}`).digest();
  return h.readUIntBE(0, 6) / 2 ** 48;
}
