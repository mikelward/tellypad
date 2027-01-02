---
trigger: always_on
alwaysApply: true
last_modified: 2027-01-02
---

# Tellypad

A home screen for Google TV (`tv.tellypad`, Kotlin, Compose): Continue watching, a dock, apps
by use, and one search for apps, settings, films and shows. `SPEC.md` holds the decisions
(change one only with its reason), `TODO.md` the plan, `docs/RELEASES.md` how builds ship.
Mirrors `mikelward/rangemo`, `simmo`, `snoozemo` and `stopdash`; `tellyport` is a source of
ideas, not a standard (maintainer, 2026-12-24). It has never run on a real TV.

## Fleet conventions

Shared by every mikelward repo and the user-level agent config; canonical in mikelward/conf
`agents/AGENTS.md`. A repo's Project section overrides it.

### This file

- **Session start**. At the start of every session, print the full absolute path of the
  `AGENTS.md` you loaded and its `last_modified` date.
- **Canonical**. AGENTS.md is canonical; `CLAUDE.md` and `GEMINI.md` point to it. Keep it
  brief, generic to all agents (noting per-agent exceptions), and under 22,000 bytes.
  Bump `last_modified` whenever you edit this file.

### Talking to the user

- **Questions**. One at a time; wait for the answer.
- **Before editing**. Before your first edit, git write, or PR for a request (including
  after a resume), output a 1–3 line summary of the concrete changes you're about to make,
  then proceed without waiting for confirmation.
- **Mistakes**. Don't apologize; state what prevents it from happening again.
- **Messages**. Beyond that pre-edit summary, send a message only for a question, a
  blocker, something to act on, or a change of plan. No progress reports or narrating
  steps.
- **Claude Code**. It reliably shows only a turn's last message; put everything there.
- **Replies**. Short, key point first, ending with open PR links and any pending
  question.
- **Commands and URLs**. Give ones that work as pasted, never placeholders: find each
  value in the repo first, and ask only for those it lacks.
- **Network access**. If you want access to a host and you can't access it or a mirror,
  ask the user to allowlist the domain(s) along with the purpose.

### Git

- **Branches**. `<agent>/<topic>` off a fresh `origin/main` (fetch by refspec). Never
  commit to `main`.
- **Your branches**. Push, force-push with lease, and delete them freely. Ask before
  touching others', `main`, settings, secrets or paid services.
- **Commits**. One per logical change; fold in review fixes.
- **Subjects**. Changelog lines: imperative, the user-visible change, ≤ 70 chars. PR
  titles match.
- **Prefixes**. `docs:`, `test:`, `build:`, `refactor:` mark what users won't notice. No
  `feat:` or `fix:`.
- **After a merge**. Branch afresh.
- **Shallow clones**. Unshallow before trusting history or calculating a version code.
- **Language**. US English everywhere.

### Pull requests

- **Opening**. Open the PR unasked; update its title and body before each push.
- **Descriptions**. Scope, rationale and test plan, plus the change's privacy,
  reliability and cost impact (say "none" where there is none).
- **TODO.md**. Tick an item off in the PR that implements it, not a follow-up. Don't
  spend a CI run on trivia.
- **Watching**. PR events plus one scheduled check (events miss CI success and Codex's
  👍).
- **Auto-merge**. Enable it on PRs that target `main`; stack dependent ones.
- **Base moved**. After a merge, tell open PRs on that base whose body ends with a session
  URL.
- **Merge or close**. Answer remaining threads and stop watching.

### Reviews

- **Codex**. It reviews automatically. Fix, decline with a reason, or defer to `TODO.md`
  every comment; reply citing the commit, then resolve (use `minimizeComment` with
  `classifier: RESOLVED` for PR-level `codex-code-review-finding` issue comments).
- **Merit**. Codex over-reads rules, privacy especially: quote and decline rather than
  cripple the code. Design changes are the user's call.
- **Verdict**. 👍 is clean, 👀 is reviewing. Only the code review gates merging: its
  findings (review comments, PR comments, reviews) block it. Security reviews often
  hang; don't wait on them.
- **Hung review**. `@codex review` after five quiet minutes, again an hour later, then
  tell the user.
- **After a 👍**. Ask before unneeded changes.
- **Reports**. Give each review's findings in your next message.

### Autonomy

- **Fix proactively**. Lint, test, presubmit, CI and review failures, unasked.
- **Proactive refactors**. Repeated bugs in one area, duplicated code, or a change with
  twins elsewhere: suggest the redesigned or shared version.
- **Drive to merge**. Once the details are agreed, see the change through unattended:
  implement it, open the PR, keep it mergeable (fix CI, answer reviews, rebase when it
  conflicts or falls behind), and merge once CI is green and Codex 👍s, or let
  auto-merge.
- **Drive**. Take `TODO.md` items one at a time and drive each to merge, until done or
  stopped.
- **Autopilot**. Drive without asking, logging guesses in `TODO.md` under *Decisions
  needing review*. Still ask before anything irreversible, outside this repo, or private.
- **Red baseline**. Fix existing failures first, in their own commit.
- **Fix fully**. Fix a reported problem's cause, everywhere it occurs (every platform,
  consumer and copy), not only the case reported.
- **Pilot first**. For fleet-wide changes, land and verify one repo (CI green and Codex 👍)
  before fanning out to the rest, so review findings are fixed once instead of across every
  PR.
- **Lasting fixes**. Fix the cause in a repo. Don't propose a step that lasts only this
  session (stopping a service, a setting in this container) or a hand edit to a dotfile:
  neither persists.

### Quality

- **Tests**. Every behavior change gets one; a bug fix's fails first. Assert behavior,
  not structure. No sleeps or retries; never disable a failing check.
- **Docs**. Keep `SPEC.md` and `README.md` current.
- **CI**. Wait for it before claiming success.
- **Errors**. Never swallow one silently: every catch logs it with context (no user
  data), cleans up what the `try` acquired, and handles the case explicitly. To ignore
  one on purpose, say why in a comment and still log it at debug level.
- **Logs**. Every process logs that it started, that it ended and how, and each error,
  where that outlasts it, a logout and a reboot: the journal, or a file under
  `~/.local/state`. Never only `/tmp`, a runtime directory or `/dev/null`.
- **Cost**. State the cost and reliability of new dependencies or services up front.
- **Privacy**. No user data (personal paths, hostnames, tokens, keys, private remotes)
  leaves this machine; use placeholders.
- **Portability**. Flag anything that won't run on Linux and macOS.
- **UI text**. Words a person would say, as few as do the job. Say what a setting does;
  leave out what works by default, what the screen already shows, and how it works.
- **Terminology**. Standard domain terms, never coined ones: "Text console layout is
  Dvorak", not "The text consoles type Dvorak"; "dimming inactive windows", not "the dim".

## Project

### Principles, in order

1. Never trap the user: the TV's settings and Google's home screen stay reachable, whatever
   Tellypad's Home and mic button settings are.
2. Remote first: every screen works with only the arrow keys, OK and Back, and something is
   always selected.
3. Hold still: nothing the user is about to select moves or changes.
4. Show something at once from what's saved, and fill it in later.
5. Never fail silently: say what didn't open, and offer the next best thing.
6. Only claim what's known: a missing rating, region or time left is left out, not guessed.

### Rules

- **Logic**. Ranking, search, service choice and provider parsing live in the plain-Kotlin
  `:core` module, tested on the JVM. Android code stays thin.
- **Main thread**. No I/O, binder query or work that scales with input on it.
- **Focus**. A change to a screen gets a test that drives it with key events.
- **Privacy**. Apps, viewing, searches and audio device names stay on the TV, except what
  `docs/PRIVACY.md` lists. Anything new leaving it is a product decision. The debug log never
  carries a title, a search, a device name or a key.
- **Other apps' data**. A link from another app opens only that app, and only what it exports.
- **Play policy questions**. Accessibility, notification access and Data Safety go to the user
  with the policy text, even on autopilot.
- **Build**. `./gradlew test koverVerify` and `./gradlew lint`;
  `.claude/hooks/session-start.sh` sets up the SDK. There's no TV here: say what you couldn't
  verify, and add it to `SPEC.md` *To find out on a real TV*.
- **Screenshots**. Every UI change includes screenshots of the changed UI in chat.
  `./gradlew test -Proborazzi.test.record=true` re-records `app/src/test/snapshots/images`;
  commit the PNGs with the change. CI re-records and fails when any pixel differs.
- **UI**. 4dp grid at 960×540dp, short copy, standard Material icons, and the look of
  `docs/mocks/`. Dark by default; household profiles can opt into a light pastel theme.
- **Logging**. Through `TellypadLog` (mikelward/androidlog), never `android.util.Log`: a format
  string plus arguments, one line per decision, with the reason. Every catch logs with
  `failure(e, ...)`.
- **What's new**. Title every commit and PR like a changelog line: an imperative verb, then
  the feature in the user's words, sentence case, ≤ ~70 chars, e.g. `Fix …`, `Improve …`,
  `Add …` (scenario, mechanism, symbols: the body).
- **Prefixes**. Prefix a subject with no user-visible effect, overriding the fleet's list:
  `ci:`, `docs:`, `todo:` (`TODO.md` alone), `internal:`, `refactor:`, `test:`/`tests:`. Never
  `build:`. A shipped dependency is bare. The docs lane accepts only `docs:` and `todo:`.
- **After a merge**. Report the `versionCode` (`git rev-list --count origin/main` after an
  unshallowed refspec fetch): `Need versionCode 174 (98089d4) or higher to test PR #108's
  fix`.
- **Release notes since N**. Up to five `• ` bullets worded as titles in one code block, for
  commits N+1..`origin/main` (fetched and unshallowed). One per feature, ranked by what the
  user risks without it. Skip prefixed commits, and dependency bumps unless nothing else
  changed; range above, omissions below.
