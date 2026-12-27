// What to ask OpenLigaDB for and when, and what to keep of its answers. No I/O here.
//
// Its terms (www.openligadb.de/nutzungsbedingungen) ask for at most one request per league every 30 to
// 60 seconds during games and a few a day otherwise, to look at the last change first, and to back off
// when it fails.

const MINUTE = 60_000;
const HOUR = 60 * MINUTE;

export const CREDIT = 'Daten von OpenLigaDB (www.openligadb.de), lizenziert unter ODbL 1.0';
export const LICENSE = 'https://opendatacommons.org/licenses/odbl/1-0/';

/** The league ids the app uses, and OpenLigaDB's. */
export const LEAGUES = { 'ger.1': 'bl1' };

const WHOLE_INTERVAL = 6 * HOUR;
/** Long enough for extra time and a late start. */
const GAME_LENGTH = 3 * HOUR;
const LONGEST_BACKOFF = HOUR;
/** Past this without word during a game, it isn't known whether it's still on. */
const STALE_DURING_GAME = 15 * MINUTE;
const STALE = 3 * 24 * HOUR;

/** The year a German season starts in. The new one counts from July. */
export function season(now) {
  const date = new Date(now);
  return date.getUTCMonth() >= 6 ? date.getUTCFullYear() : date.getUTCFullYear() - 1;
}

/** A game without its score, which the app never shows. Null if it's missing something needed. */
export function game(match) {
  const start = Date.parse(match?.matchDateTimeUTC);
  const home = team(match?.team1);
  const away = team(match?.team2);
  if (!Number.isInteger(match?.matchID) || Number.isNaN(start) || !home || !away) return null;
  return {
    id: match.matchID,
    round: match.group?.groupOrderID ?? null,
    start: new Date(start).toISOString(),
    finished: match.matchIsFinished === true,
    home,
    away,
  };
}

function team(raw) {
  if (!Number.isInteger(raw?.teamId) || !raw.teamName) return null;
  return { id: raw.teamId, name: raw.teamName, shortName: raw.shortName || raw.teamName };
}

export function games(matches) {
  if (!Array.isArray(matches)) throw new Error('not a list of games');
  const found = matches.map(game).filter(Boolean);
  if (found.length === 0) throw new Error('no games');
  return found;
}

/** The rounds with a game that should be on now. */
export function roundsOn(saved, now) {
  const on = (saved?.games ?? []).filter((g) => {
    const since = now - Date.parse(g.start);
    return !g.finished && g.round !== null && since >= 0 && since < GAME_LENGTH;
  });
  return [...new Set(on.map((g) => g.round))];
}

/** Whether to ask for the whole season, check the rounds being played, or wait. */
export function due(saved, now) {
  if (now < (saved?.retryAt ?? 0)) return { kind: 'wait' };
  if (!saved?.games || now - saved.wholeAt >= WHOLE_INTERVAL) return { kind: 'whole' };
  const rounds = roundsOn(saved, now);
  return rounds.length > 0 ? { kind: 'rounds', rounds } : { kind: 'wait' };
}

export function failed(saved, now) {
  const failures = (saved?.failures ?? 0) + 1;
  return { ...saved, failures, retryAt: now + Math.min(MINUTE * 2 ** failures, LONGEST_BACKOFF) };
}

/** Replaces the games of [saved] that [latest] has, and adds any new ones. */
export function merge(saved, latest) {
  const byId = new Map([...saved, ...latest].map((g) => [g.id, g]));
  return [...byId.values()];
}

/** What the app gets: games from a day ago to a week ahead, and the season's teams. Null if too old to trust. */
export function answer(saved, now) {
  if (!saved?.games) return null;
  const age = now - saved.checkedAt;
  if (age > STALE || (roundsOn(saved, now).length > 0 && age > STALE_DURING_GAME)) return null;
  const teams = new Map(saved.games.flatMap((g) => [g.home, g.away]).map((t) => [t.id, t]));
  return {
    source: CREDIT,
    license: LICENSE,
    checkedAt: new Date(saved.checkedAt).toISOString(),
    games: saved.games
      .filter((g) => Date.parse(g.start) > now - 24 * HOUR && Date.parse(g.start) < now + 8 * 24 * HOUR)
      .sort((a, b) => a.start.localeCompare(b.start) || a.id - b.id)
      .map(({ round, ...rest }) => rest),
    teams: [...teams.values()].sort((a, b) => a.id - b.id),
  };
}
