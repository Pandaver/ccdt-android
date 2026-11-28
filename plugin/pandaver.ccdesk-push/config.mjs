import { readFileSync } from 'node:fs';
import { join } from 'node:path';

// The settings, which the service hands each command as CLAUDE_PLUGIN_OPTION_<KEY>, as text: read back by the type
// plugin.json gives each.
const { userConfig } = JSON.parse(readFileSync(join(import.meta.dirname, '.claude-plugin/plugin.json'), 'utf8'));
export const config = Object.fromEntries(
  Object.entries(userConfig).flatMap(([key, { type }]) => {
    const text = process.env[`CLAUDE_PLUGIN_OPTION_${key.toUpperCase()}`];
    if (text === undefined) return [];
    return [[key, type === 'boolean' ? text === 'true' : type === 'number' ? Number(text) : text]];
  }),
);
