import { HDNodeWallet } from 'ethers';

// Derive deposit address #index from an account-level xpub (path .../0/index).
// Only the public key is needed, so a server compromise cannot spend deposits.
export function deriveAddress(xpub, index) {
  if (!xpub) throw new Error('DEPOSIT_XPUB is not configured');
  return HDNodeWallet.fromExtendedKey(xpub).deriveChild(0).deriveChild(index).address.toLowerCase();
}
