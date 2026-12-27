# Tellypad's server

A Cloudflare Worker that keeps one copy of the Bundesliga's games for every TV, as
[OpenLigaDB's terms](https://www.openligadb.de/nutzungsbedingungen) ask of an app with many users. How to
set it up: [`docs/RELEASES.md`](../docs/RELEASES.md).

- `GET /v1/football/ger.1`: games from a day ago to a week ahead, and the season's teams. It leaves out
  scores. 503 if what it has is too old to trust.
- Every minute it decides whether to ask OpenLigaDB: for the whole season every six hours, and once a
  minute during games, loading a round only when something in it changed. It backs off for up to an hour
  when that fails. From July it keeps last season's games until the new season has some.
- It keeps nothing about who asks. Its log is only about OpenLigaDB.

`npm test` runs the tests, with no dependencies.

The data it serves is from OpenLigaDB under [ODbL 1.0](https://opendatacommons.org/licenses/odbl/1-0/),
and each answer says so. None of it is kept in this repository: the tests' teams and games are invented,
and should stay so.
