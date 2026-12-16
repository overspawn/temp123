// Who is staff right now: the UUIDs in STAFF_UUIDS plus the "admins" list in the Minecraft plugin's config.yml on
// this machine (/opt/mc/plugins/BlockBet/config.yml, or MC_PLUGIN_CONFIG). Both are files on the server, so the
// plugin key can't make anyone staff. The file is re-read whenever it changes.
import { readFileSync, statSync } from 'node:fs';
import { config } from './config.js';

let cache = { file: null, mtime: -1, uuids: new Set() };

export function adminsFromYaml(text) {
  const out = [];
  const lines = text.split('\n');
  const i = lines.findIndex((l) => /^admins\s*:/.test(l));
  if (i < 0) return out;
  const inline = lines[i].replace(/^admins\s*:/, '').replace(/#.*/, '').trim();
  const clean = (v) => v.trim().replace(/^['"]|['"]$/g, '').toLowerCase();
  if (inline.startsWith('[')) return inline.slice(1, inline.lastIndexOf(']')).split(',').map(clean).filter(Boolean);
  for (const l of lines.slice(i + 1)) {
    if (/^\s*(#.*)?$/.test(l)) continue;
    const m = l.match(/^\s+-\s*(.+?)\s*(#.*)?$/);
    if (!m) break;
    out.push(clean(m[1]));
  }
  return out.filter(Boolean);
}

function pluginAdmins() {
  const file = config.staffConfigFile;
  try {
    const m = statSync(file).mtimeMs;
    if (cache.file !== file || cache.mtime !== m) cache = { file, mtime: m, uuids: new Set(adminsFromYaml(readFileSync(file, 'utf8'))) };
    return cache.uuids;
  } catch { return new Set(); }
}

export function staffUuids() {
  return new Set([...config.staff, ...pluginAdmins()]);
}
