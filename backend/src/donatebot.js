// Donation bot on Telegram: any player can talk to it, in a private chat. It is a different bot from the owners'
// read-only bot (src/telegram.js) and is off unless DONATE_BOT_TOKEN is set.
//
//  - Asks how many paid coins the player wants to donate, then gives a one-use command to run in Minecraft:
//    /donate <code> <amount>. The code only works for that exact amount, once, before it expires.
//  - When the coins have been burned in game, it thanks the chat that asked for the code.
//  - It never touches balances: it only issues codes and reads which ones were used (src/donate.js does the rest).
//  - Talks to api.telegram.org only; the token is never logged.
import { config } from './config.js';
import { issueCode, parseCoins, pendingThanks, markThanked } from './donate.js';

const c = (u) => (u / config.unitsPerCoin).toLocaleString('en-US', { minimumFractionDigits: 2, maximumFractionDigits: 2 });
const html = (s) => String(s).replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;');

const INTRO = () => [
  '<b>Donate coins to BlockBet</b>',
  `Send the number of coins you want to donate, for example <code>5</code> or <code>2.50</code> (${c(config.donations.min)} to ${c(config.donations.max)}).`,
  "I'll give you a one-time command to run in Minecraft.",
  '',
  "Donated coins are burned: they can't be returned and you get nothing back for them. Only paid coins can be donated, not promo coins.",
].join('\n');

/** The reply (Telegram HTML) to a message, or null to ignore it. Private chats only. */
export function donateBotReply(db, msg, now = Date.now()) {
  if (!msg?.text || msg.chat?.type !== 'private') return null;
  const text = msg.text.trim();
  const [first, ...rest] = text.split(/\s+/);
  const cmd = first.startsWith('/') ? first.split('@')[0].slice(1).toLowerCase() : null;
  if (cmd && cmd !== 'donate') return INTRO();                   // /start, /help, anything else
  const amountText = cmd ? rest.join('') : text;
  if (!amountText) return INTRO();
  const units = parseCoins(amountText);
  if (units <= 0) return 'Send an amount of coins, like <code>5</code> or <code>2.50</code> (at most 2 decimals).';
  let k;
  try { k = issueCode(db, msg.chat.id, units, now); }
  catch (e) { return html(e.message.charAt(0).toUpperCase() + e.message.slice(1)) + '.'; }
  const minutes = Math.round((k.expiresMs - now) / 60_000);
  return [
    `Run this in Minecraft within ${minutes} minutes:`,
    `<code>/donate ${k.code} ${c(k.amount).replace(/,/g, '')}</code>`,
    '',
    `It works once, for exactly ${c(k.amount)} paid coins, and you'll be asked to confirm in game. I'll message you here when it's done.`,
  ].join('\n');
}

export const thanksText = (t) => `Thank you! <b>${html(t.name ?? 'A player')}</b> donated <b>${c(t.amount)}</b> coins to BlockBet.`;

/** Send the thank-yous for donations made since the last call. send(chatId, html) -> Promise. */
export async function sendThanks(db, send, log = console) {
  for (const t of pendingThanks(db)) {
    try { await send(t.chat_id, thanksText(t)); }
    catch (e) {
      // The chat is gone or blocked the bot: no point retrying. Anything else (network, rate limit): try again later.
      if (!e.permanent) { log.error('donate bot:', e.message); return; }
      log.warn('donate bot: thank-you not delivered:', e.message);
    }
    markThanked(db, t.code);
  }
}

// ------------------------------------------------------------------ connection

export function startDonateBot(db, { token = config.donations.botToken, fetchImpl = fetch, log = console } = {}) {
  if (!token) return null;
  if (token === config.telegram.token) { log.warn('DONATE_BOT_TOKEN must be a different bot from TELEGRAM_BOT_TOKEN: the donation bot stays off'); return null; }
  const api = async (method, body) => {
    const r = await fetchImpl(`https://api.telegram.org/bot${token}/${method}`, {
      method: 'POST', headers: { 'content-type': 'application/json' }, body: JSON.stringify(body) });
    const j = await r.json();
    if (!j.ok) {
      const e = new Error(`telegram ${method}: ${j.description ?? r.status}`);
      e.permanent = j.error_code === 400 || j.error_code === 403;
      throw e;
    }
    return j.result;
  };
  const send = (chatId, text) => api('sendMessage', { chat_id: chatId, text: text.slice(0, 4000), parse_mode: 'HTML' });
  let offset = 0, stopped = false;
  (async () => {
    await api('setMyCommands', { commands: [{ command: 'donate', description: 'Donate coins to BlockBet' }] }).catch(() => {});
    while (!stopped) {
      try {
        for (const u of await api('getUpdates', { offset, timeout: 30, allowed_updates: ['message'] })) {
          offset = u.update_id + 1;
          const text = (() => { try { return donateBotReply(db, u.message); } catch (e) { log.error('donate bot:', e.message); return 'Something went wrong. Try again in a moment.'; } })();
          if (text) await send(u.message.chat.id, text).catch((e) => log.error('donate bot:', e.message));
        }
      } catch (e) { log.error('donate bot:', e.message); await new Promise((r) => setTimeout(r, 5000)); }
    }
  })();
  let busy = false;
  const timer = setInterval(async () => {
    if (busy) return;
    busy = true;
    try { await sendThanks(db, send, log); } catch (e) { log.error('donate bot:', e.message); } finally { busy = false; }
  }, 5_000);
  return { stop() { stopped = true; clearInterval(timer); } };
}
