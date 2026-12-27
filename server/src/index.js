import { LEAGUES, answer, due, failed, games, merge, season } from './openligadb.js';

const API = 'https://api.openligadb.de';
const USER_AGENT = 'Tellypad/1.0 (+https://github.com/mikelward/tellypad)';
const MAX_JITTER = 10_000;

/** The one copy of each league's games. There's a single one of these, so OpenLigaDB is asked once. */
export class Games {
  constructor(state, env, deps = {}) {
    this.storage = state.storage;
    this.fetch_ = deps.fetch ?? ((...args) => fetch(...args));
    this.now = deps.now ?? Date.now;
    this.sleep = deps.sleep ?? ((ms) => new Promise((done) => setTimeout(done, ms)));
  }

  async fetch(request) {
    const { pathname } = new URL(request.url);
    if (pathname === '/refresh') {
      for (const league of Object.keys(LEAGUES)) await this.refresh(league);
      return new Response(null, { status: 204 });
    }
    const body = answer(await this.storage.get(pathname.slice(1)), this.now());
    return body ? Response.json(body) : Response.json({ error: 'no recent games' }, { status: 503 });
  }

  async refresh(league) {
    const saved = await this.storage.get(league);
    const todo = due(saved, this.now());
    if (todo.kind === 'wait') return;
    // So OpenLigaDB doesn't hear from everyone on the minute.
    await this.sleep(Math.random() * MAX_JITTER);
    const at = this.now();
    try {
      const next = todo.kind === 'whole' ? await this.whole(league, saved, at) : await this.rounds(league, saved, todo.rounds);
      await this.storage.put(league, { ...next, checkedAt: at, failures: 0, retryAt: 0 });
      if (todo.kind === 'whole') console.log(`${league}: loaded ${next.games.length} games`);
    } catch (e) {
      const next = failed(saved, at);
      await this.storage.put(league, next);
      console.warn(`${league}: couldn't load ${todo.kind}, failure ${next.failures}: ${e.name}: ${e.message}`);
    }
  }

  /** The season's games, or last season's until the new one has any. */
  async whole(league, saved, at) {
    const year = season(at);
    const load = (y) => this.get(`getmatchdata/${LEAGUES[league]}/${y}`);
    const loaded = (y, matches) => ({ season: y, wholeAt: at, changed: {}, games: games(matches) });
    const matches = await load(year);
    const notYet = Array.isArray(matches) && matches.length === 0 && saved?.season !== year;
    if (!notYet) return loaded(year, matches);
    console.log(`${league}: no games for ${year} yet, using last season's`);
    return saved?.games ? { ...saved, wholeAt: at } : loaded(year - 1, await load(year - 1));
  }

  /** Loads each round only if OpenLigaDB says something in it changed. */
  async rounds(league, saved, rounds) {
    const next = { ...saved, changed: { ...saved.changed } };
    for (const round of rounds) {
      const path = `${LEAGUES[league]}/${saved.season}/${round}`;
      const changed = await this.get(`getlastchangedate/${path}`);
      if (changed === next.changed[round]) continue;
      next.games = merge(next.games, games(await this.get(`getmatchdata/${path}`)));
      next.changed[round] = changed;
    }
    return next;
  }

  async get(path) {
    const response = await this.fetch_(`${API}/${path}`, {
      headers: { Accept: 'application/json', 'User-Agent': USER_AGENT },
      signal: AbortSignal.timeout(15_000),
    });
    if (!response.ok) {
      await response.body?.cancel();
      throw new Error(`OpenLigaDB returned ${response.status}`);
    }
    return response.json();
  }
}

const only = (env) => env.GAMES.get(env.GAMES.idFromName('games'));

export default {
  async fetch(request, env) {
    const league = new URL(request.url).pathname.match(/^\/v1\/football\/([a-z0-9.]+)$/)?.[1];
    if (!league || !Object.hasOwn(LEAGUES, league)) return new Response('Not found', { status: 404 });
    if (request.method !== 'GET') return new Response('Method not allowed', { status: 405, headers: { Allow: 'GET' } });
    // A request of its own, so nothing about who asked goes any further.
    const response = await only(env).fetch(`https://games/${league}`);
    return new Response(response.body, {
      status: response.status,
      headers: {
        'Content-Type': 'application/json; charset=utf-8',
        'Cache-Control': response.ok ? 'public, max-age=30' : 'no-store',
      },
    });
  },

  async scheduled(_event, env) {
    await only(env).fetch('https://games/refresh');
  },
};
