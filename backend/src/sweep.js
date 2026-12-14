import { HDNodeWallet, Mnemonic } from 'ethers';

export const GAS_LIMIT = 21_000n;

// Decide what to move. balances: [{ index, address, balance(bigint) }].
// Each sweep sends (balance - fee) so the address ends at exactly 0. Anything where the
// net amount would not exceed the fee is skipped as not worth moving.
export function planSweep(entries, { maxFeePerGas, gasLimit = GAS_LIMIT }) {
  const fee = gasLimit * maxFeePerGas;
  const moves = [], skipped = [];
  for (const e of entries) {
    const value = e.balance - fee;
    if (e.balance === 0n) continue;
    if (value <= fee) skipped.push({ ...e, reason: 'too small to be worth the gas' });
    else moves.push({ ...e, fee, value });
  }
  return { moves, skipped, fee };
}

// Rebuild the signing wallet for deposit #index and refuse if it is not the address we
// recorded, so a wrong seed can never send anything.
export function signerFor(mnemonicPhrase, index, expectedAddress) {
  const root = HDNodeWallet.fromMnemonic(Mnemonic.fromPhrase(mnemonicPhrase.trim().toLowerCase()), "m/44'/60'/0'");
  const w = root.deriveChild(0).deriveChild(index);
  if (w.address.toLowerCase() !== expectedAddress.toLowerCase())
    throw new Error(`seed does not match deposit address #${index} (wrong seed?)`);
  return w;
}
