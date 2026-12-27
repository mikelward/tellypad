import assert from 'node:assert/strict';
import { test } from 'node:test';
import worker, { Games } from '../src/index.js';

const KICKOFF = Date.parse('2026-12-19T14:30:00Z');
const MINUTE = 60_000;
const HOUR = 60 * MINUTE;

/** Invented teams and games, in OpenLigaDB's format. */
function match(id, start, finished = false, round = 14) {
  return {
    matchID: id,
    matchDateTimeUTC: start,
    group: { groupOrderID: round },
    team1: { teamId: 1, teamName: 'FC Beispiel', shortName: 'Beispiel', teamIconUrl: 'https://example.com/1.png' },
    team2: { teamId: 2, teamName: 'SV Muster', shortName: '' },
    matchIsFinished: finished,
    matchResults: [{ pointsTeam1: 3, pointsTeam2: 1 }],
  };
}

function setUp({ now = KICKOFF - 24 * HOUR } = {}) {
  const clock = { now };
  const saved = new Map();
  const asked = [];
  const upstream = {
    'getmatchdata/bl1/2026': [match(10, '2026-12-19T14:30:00Z'), match(11, '2027-05-01T13:30:00Z', false, 30)],
    'getmatchdata/bl1/2026/14': [match(10, '2026-12-19T14:30:00Z')],
    'getlastchangedate/bl1/2026/14': 'a',
  };
  const object = new Games(
    { storage: { get: async (k) => structuredClone(saved.get(k)), put: async (k, v) => void saved.set(k, structuredClone(v)) } },
    {},
    {
      now: () => clock.now,
      sleep: async () => {},
      fetch: async (url, { headers }) => {
        assert.match(headers['User-Agent'], /Tellypad/);
        const path = url.replace('https://api.openligadb.de/', '');
        asked.push(path);
        const body = upstream[path];
        return typeof body === 'number' ? new Response(null, { status: body }) : Response.json(body);
      },
    },
  );
  const env = { GAMES: { idFromName: (n) => n, get: () => ({ fetch: (url) => object.fetch(new Request(url)) }) } };
  return {
    clock, asked, upstream,
    tick: () => worker.scheduled({}, env),
    ask: (path = '/v1/football/ger.1', init) => worker.fetch(new Request(`https://server.example${path}`, init), env),
  };
}

test('serves the coming week without scores, with the credit and license', async () => {
  const s = setUp();
  await s.tick();
  const response = await s.ask();
  assert.equal(response.status, 200);
  const text = await response.text();
  assert.doesNotMatch(text, /points|example\.com/);
  const body = JSON.parse(text);
  assert.match(body.source, /OpenLigaDB.*ODbL 1\.0/);
  assert.equal(body.license, 'https://opendatacommons.org/licenses/odbl/1-0/');
  assert.deepEqual(body.games, [{
    id: 10, start: '2026-12-19T14:30:00.000Z', finished: false,
    home: { id: 1, name: 'FC Beispiel', shortName: 'Beispiel' },
    away: { id: 2, name: 'SV Muster', shortName: 'SV Muster' },
  }]);
  assert.equal(body.teams.length, 2);
});

test('asks OpenLigaDB on a schedule, however many people ask', async () => {
  const s = setUp();
  await s.tick();
  for (let i = 0; i < 20; i++) await s.ask();
  s.clock.now += MINUTE;
  await s.tick();
  assert.deepEqual(s.asked, ['getmatchdata/bl1/2026']);
  s.clock.now += 6 * HOUR;
  await s.tick();
  assert.equal(s.asked.length, 2);
});

test('during a game, loads its round only when something changed', async () => {
  const s = setUp({ now: KICKOFF - HOUR });
  await s.tick();
  s.clock.now = KICKOFF + MINUTE;
  await s.tick();
  s.clock.now += MINUTE;
  await s.tick();
  assert.deepEqual(s.asked.slice(1), [
    'getlastchangedate/bl1/2026/14', 'getmatchdata/bl1/2026/14', 'getlastchangedate/bl1/2026/14',
  ]);
  s.upstream['getlastchangedate/bl1/2026/14'] = 'b';
  s.upstream['getmatchdata/bl1/2026/14'] = [match(10, '2026-12-19T14:30:00Z', true)];
  s.clock.now = KICKOFF + 2 * HOUR;
  await s.tick();
  assert.equal((await (await s.ask()).json()).games[0].finished, true);
  const asked = s.asked.length;
  s.clock.now += MINUTE;
  await s.tick();
  assert.equal(s.asked.length, asked);
});

test('backs off while OpenLigaDB fails, and says nothing about a game it lost sight of', async (t) => {
  t.mock.method(console, 'warn', () => {});
  const s = setUp({ now: KICKOFF - HOUR });
  await s.tick();
  s.upstream['getlastchangedate/bl1/2026/14'] = 503;
  s.clock.now = KICKOFF;
  for (let i = 0; i < 30; i++) {
    await s.tick();
    s.clock.now += MINUTE;
  }
  // After 2, 4, 8 and then 16 minutes.
  assert.equal(s.asked.length - 1, 4);
  assert.equal((await s.ask()).status, 503);
  s.upstream['getlastchangedate/bl1/2026/14'] = 'b';
  s.clock.now += HOUR;
  await s.tick();
  assert.equal((await s.ask()).status, 200);
});

test('keeps the last games when an answer has none', async (t) => {
  t.mock.method(console, 'warn', () => {});
  const s = setUp();
  await s.tick();
  s.upstream['getmatchdata/bl1/2026'] = [];
  s.clock.now += 6 * HOUR;
  await s.tick();
  assert.equal((await (await s.ask()).json()).games.length, 1);
});

test('starts the new season in July', async () => {
  const s = setUp({ now: Date.parse('2027-07-01T00:00:00Z') });
  s.upstream['getmatchdata/bl1/2027'] = [match(20, '2027-07-03T14:30:00Z')];
  await s.tick();
  assert.deepEqual(s.asked, ['getmatchdata/bl1/2027']);
});

test('keeps last season until the new one has games', async () => {
  const s = setUp({ now: Date.parse('2027-06-30T12:00:00Z') });
  s.upstream['getmatchdata/bl1/2027'] = [];
  await s.tick();
  for (let i = 0; i < 5 * 24; i++) {
    s.clock.now += HOUR;
    await s.tick();
  }
  const response = await s.ask();
  assert.equal(response.status, 200);
  assert.equal((await response.json()).teams.length, 2);
  // Still every six hours: once for last season and then for the new one.
  assert.equal(s.asked.length, 1 + 5 * 4);
  assert.equal(s.asked.at(-1), 'getmatchdata/bl1/2027');
  s.upstream['getmatchdata/bl1/2027'] = [match(20, '2027-07-06T14:30:00Z')];
  s.clock.now += 6 * HOUR;
  await s.tick();
  assert.deepEqual((await (await s.ask()).json()).games.map((g) => g.id), [20]);
});

test('starts with last season when the new one has no games yet', async () => {
  const s = setUp({ now: Date.parse('2027-07-02T00:00:00Z') });
  s.upstream['getmatchdata/bl1/2027'] = [];
  await s.tick();
  assert.deepEqual(s.asked, ['getmatchdata/bl1/2027', 'getmatchdata/bl1/2026']);
  assert.equal((await (await s.ask()).json()).teams.length, 2);
});

test('answers only for its leagues', async () => {
  const s = setUp();
  assert.equal((await s.ask()).status, 503);
  assert.equal((await s.ask('/v1/football/eng.1')).status, 404);
  assert.equal((await s.ask('/v1/football/constructor')).status, 404);
  assert.equal((await s.ask('/refresh')).status, 404);
  assert.equal((await s.ask('/v1/football/ger.1', { method: 'POST' })).status, 405);
  assert.deepEqual(s.asked, []);
});
