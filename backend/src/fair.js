import { createHash, createHmac, randomBytes } from 'node:crypto';

export const newSeed = () => randomBytes(32).toString('hex');
export const hashSeed = (seed) => createHash('sha256').update(seed).digest('hex');

// Deterministic float in [0,1) from (serverSeed, clientSeed, nonce[, cursor]).
// Players see hashSeed(serverSeed) before betting and the seed itself after rotating,
// so every past result can be recomputed. cursor > 0 gives extra numbers for the same
// bet (used to place mines).
export function roll(serverSeed, clientSeed, nonce, cursor = 0) {
  const msg = cursor === 0 ? `${clientSeed}:${nonce}` : `${clientSeed}:${nonce}:${cursor}`;
  const h = createHmac('sha256', serverSeed).update(msg).digest();
  return h.readUIntBE(0, 6) / 2 ** 48;
}
