// Host-private projection of @deepseek-ai/dsh-home-paths@0.3.0-rc.2 (MIT).
// Source: package/lib/index.js, resolveDshHome(configured, env?). Lock SRI:
// sha512-M6UtF3Y5g39VifM9Ry3Xe3MXFmjf+0vCsR/1b9jo1xFypmpwv6l+ABt9rfg8JcySwOVgLqYweQ9GkyysOJs5QQ==
// @ccch1mneyyy/dsh-media@0.4.0 calls this peer root with config.dshHome,
// then appends media/dsh-media or media/dsh-media/budget. The host supplies
// home after SessionContext.directory('.maple-data', '.dsh') has prepared it.
import { basename, dirname, isAbsolute, normalize, sep } from 'node:path';

const directoryPath = value => {
  const path = normalize(value);
  return path.endsWith(sep) ? path.slice(0, -1) : path;
};

const configuredHome = new URL(import.meta.url).searchParams.get('home');
if (!configuredHome || configuredHome.includes('\0') || !isAbsolute(configuredHome)) {
  throw Error('Plugin private home is not configured');
}
const pluginHome = directoryPath(configuredHome);
if (basename(pluginHome) !== '.dsh' || basename(dirname(pluginHome)) !== '.maple-data') {
  throw Error('Invalid plugin private home');
}

export function resolveDshHome(configured) {
  if (configured !== undefined && configured !== null &&
      (typeof configured !== 'string' || configured.includes('\0') || !isAbsolute(configured) || directoryPath(configured) !== pluginHome)) {
    throw Error('Configured home is outside the plugin private directory');
  }
  return pluginHome;
}
