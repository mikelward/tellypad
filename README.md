# Tellypad

[![CI (main)](https://github.com/mikelward/tellypad/actions/workflows/ci.yml/badge.svg?branch=main&event=push)](https://github.com/mikelward/tellypad/actions/workflows/ci.yml?query=branch%3Amain+event%3Apush)
[![Release](https://github.com/mikelward/tellypad/actions/workflows/release.yml/badge.svg?branch=main)](https://github.com/mikelward/tellypad/actions/workflows/release.yml?query=branch%3Amain)
· [Releases](https://github.com/mikelward/tellypad/releases)

A home screen for Google TV that gets you to something to watch in a few presses.

- **What it does and why**: [SPEC.md](SPEC.md)
- **Plan**: [TODO.md](TODO.md)
- **Installing it on a TV, or a phone to try it**: [docs/RELEASES.md](docs/RELEASES.md)
- **Engineering conventions**: [AGENTS.md](AGENTS.md)

**Status: ready to try.** It has never run on a real TV; what's still to find out is in
[SPEC.md](SPEC.md#to-find-out-on-a-real-tv).

## Modules

`:core` is a plain Kotlin JVM module with the ranking, search and service rules
(`./gradlew :core:test` needs no Android SDK). `:app` holds the screens and everything Android.
