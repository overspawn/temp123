// Leaderboards. Players who made a stat private still hold their rank but show as hidden.
export const PERIODS = { all: null, month: '-30 days', week: '-7 days', day: '-1 day' };
export const BOARDS = {
  winners:  { sql: 'SUM(b.payout - b.wager)', having: '> 0', privacy: 'private_profit', label: 'Biggest Winners' },
  losers:   { sql: 'SUM(b.wager - b.payout)', having: '> 0', privacy: 'private_profit', label: 'Biggest Losers' },
  wagered:  { sql: 'SUM(b.wager)', having: '> 0', privacy: 'private_wagered', label: 'Top Wagers' },
  wins:     { sql: 'MAX(b.payout - b.wager)', having: '> 0', privacy: 'private_profit', label: 'Biggest Wins' },
  losses:   { sql: 'MAX(b.wager - b.payout)', having: '> 0', privacy: 'private_profit', label: 'Biggest Losses' },
  luckiest: { sql: 'MAX(CAST(b.payout AS REAL) / b.wager)', having: '> 1', privacy: 'private_profit', label: 'Luckiest Wins', multiplier: true },
};

function rows(db, board, period) {
  const b = BOARDS[board], p = PERIODS[period];
  if (!b || p === undefined) throw new Error('unknown board or period');
  return db.prepare(`SELECT u.id, u.mc_uuid uuid, u.name, u.${b.privacy} private, ${b.sql} value
    FROM bets b JOIN users u ON u.id = b.user_id
    ${p ? `WHERE b.created_at >= datetime('now', '${p}')` : ''}
    GROUP BY u.id HAVING value ${b.having} ORDER BY value DESC, u.id`).all();
}

const show = (r, i, viewerId) => ({
  rank: i + 1, value: r.value,
  hidden: !!r.private && r.id !== viewerId,
  name: r.private && r.id !== viewerId ? null : r.name,
  uuid: r.private && r.id !== viewerId ? null : r.uuid,
});

export function leaderboard(db, board, period = 'all', page = 0, viewerId = null, size = 10) {
  const all = rows(db, board, period);
  return { board, label: BOARDS[board].label, multiplier: !!BOARDS[board].multiplier, period, page, pages: Math.max(1, Math.ceil(all.length / size)),
           rows: all.slice(page * size, page * size + size).map((r, i) => show(r, page * size + i, viewerId)) };
}

// Ranks of one player on every board. Others' private boards come back hidden.
export function ranks(db, targetId, period = 'all', viewerId = null) {
  const out = {};
  for (const board of Object.keys(BOARDS)) {
    const all = rows(db, board, period);
    const i = all.findIndex((r) => r.id === targetId);
    const hidden = i >= 0 && all[i].private && targetId !== viewerId;
    out[board] = i < 0 ? null : hidden ? { hidden: true } : { rank: i + 1, value: all[i].value };
  }
  return out;
}
