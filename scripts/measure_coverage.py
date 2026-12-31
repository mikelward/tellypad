#!/usr/bin/env python3
"""Measure film and show title coverage across Tellypad's data sources by country.

Runs keyless sources (Wikidata direct-link IDs and TVmaze) out of the box, and adds
TMDB and/or the Streaming Availability API (Movie of the Night v4) whenever
TMDB_API_KEY and/or STREAMING_AVAILABILITY_API_KEY are set in the environment.

Standard library only. Example:
    python3 scripts/measure_coverage.py
    TMDB_API_KEY=... STREAMING_AVAILABILITY_API_KEY=... python3 scripts/measure_coverage.py
"""

from __future__ import annotations

import argparse
import json
import os
import re
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
from dataclasses import dataclass
from typing import Callable, Iterable

USER_AGENT = "tellypad-coverage-benchmark/1.0 (https://github.com/mikelward/tellypad)"
DEFAULT_TIMEOUT_SECONDS = 15

# Wikidata properties mirrored from core/.../WikidataLinks.kt.
WIKIDATA_PROPERTIES: dict[str, str] = {
    "P1874": "netflix",
    "P13902": "disney",
    "P7595": "disney",
    "P7596": "disney",
    "P8055": "prime",
    "P14462": "prime",
    "P9586": "appletv",
    "P9751": "appletv",
    "P6466": "hulu",
    "P6467": "hulu",
    "P827": "iplayer",
    "P7299": "mubi",
    "P11330": "crunchyroll",
    "P8298": "hbomax",
    "P7760": "tubi",
    "P7761": "tubi",
    "P7334": "fandango",
}
WIKIDATA_SUPPORTED_SERVICES: frozenset[str] = frozenset(WIKIDATA_PROPERTIES.values())
HBO_MAX_UUID_RE = re.compile(r"^(show|movie)/[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")

# TMDB provider names mirrored from core/.../Services.kt.
TMDB_PROVIDERS: dict[str, tuple[str, ...]] = {
    "youtube": ("youtube", "youtube free"),
    "netflix": ("netflix",),
    "iplayer": ("bbc iplayer",),
    "prime": ("amazon prime video", "prime video", "amazon video"),
    "disney": ("disney plus", "disney+"),
    "appletv": ("apple tv", "apple tv plus", "apple tv+", "apple tv store"),
    "hulu": ("hulu",),
    "hbomax": ("hbo max", "max"),
    "itvx": ("itvx",),
    "channel4": ("channel 4", "channel 4 plus"),
    "channel5": ("my5", "channel 5", "5"),
    "u": ("u", "uktv play"),
    "stv": ("stv player",),
    "skygo": ("sky go",),
    "paramount-us": ("paramount plus", "paramount+", "paramount plus essential", "paramount plus premium"),
    "paramount-intl": ("paramount plus", "paramount+", "paramount plus premium"),
    "now": ("now tv", "now tv cinema", "now"),
    "mubi": ("mubi",),
    "bfi": ("bfi player",),
    "rakuten": ("rakuten tv",),
    "crunchyroll": ("crunchyroll",),
    "iview": ("abc iview",),
    "sbs": ("sbs on demand",),
    "7plus": ("7plus",),
    "9now": ("9now",),
    "tenplay": ("10 play", "10", "network 10"),
    "tvnz": ("tvnz+", "tvnz"),
    "threenow": ("threenow", "three now"),
    "maoriplus": ("māori+", "maori+"),
    "ard": ("ard mediathek",),
    "zdf": ("zdf",),
    "rtlplus": ("rtl+", "rtl plus"),
    "joyn": ("joyn",),
    "joyn-at": ("joyn",),
    "orfon": ("orf on",),
    "servustv": ("servustv on",),
    "stan": ("stan",),
    "binge": ("binge",),
    "foxtel": ("foxtel now", "foxtel"),
    "peacock": ("peacock", "peacock premium", "peacock premium plus"),
    "discovery": ("discovery+", "discovery +", "discovery plus"),
    "fandango": ("fandango at home", "vudu"),
    "philo": ("philo",),
    "fubo": ("fubotv", "fubo"),
    "youtubetv": ("youtube tv",),
    "amcplus": ("amc+", "amc plus"),
    "pbs": ("pbs", "thirteen", "weta+", "kqed"),
    "pbskids": ("pbs kids",),
    "tubi": ("tubi", "tubi tv"),
    "plutotv": ("pluto tv",),
}

# Streaming Availability API v4 service IDs mirrored from core/.../StreamingAvailability.kt.
STREAMING_API_SERVICES: dict[str, str] = {
    "netflix": "netflix",
    "iplayer": "iplayer",
    "bbciplayer": "iplayer",
    "prime": "prime",
    "amazon": "prime",
    "disney": "disney",
    "disneyplus": "disney",
    "apple": "appletv",
    "appletv": "appletv",
    "hulu": "hulu",
    "hbo": "hbomax",
    "hbomax": "hbomax",
    "max": "hbomax",
    "itvx": "itvx",
    "itv": "itvx",
    "all4": "channel4",
    "channel4": "channel4",
    "my5": "channel5",
    "channel5": "channel5",
    "uktvplay": "u",
    "u": "u",
    "stv": "stv",
    "stvplayer": "stv",
    "sky": "skygo",
    "skygo": "skygo",
    "now": "now",
    "nowtv": "now",
    "mubi": "mubi",
    "bfi": "bfi",
    "bfiplayer": "bfi",
    "rakuten": "rakuten",
    "rakutentv": "rakuten",
    "crunchyroll": "crunchyroll",
    "iview": "iview",
    "abciview": "iview",
    "sbs": "sbs",
    "sbsondemand": "sbs",
    "7plus": "7plus",
    "9now": "9now",
    "10play": "tenplay",
    "tenplay": "tenplay",
    "tvnz": "tvnz",
    "tvnzplus": "tvnz",
    "threenow": "threenow",
    "ard": "ard",
    "ardmediathek": "ard",
    "zdf": "zdf",
    "zdfmediathek": "zdf",
    "rtlplus": "rtlplus",
    "rtl": "rtlplus",
    "orf": "orfon",
    "orfon": "orfon",
    "servustv": "servustv",
    "stan": "stan",
    "binge": "binge",
    "foxtel": "foxtel",
    "foxtelnow": "foxtel",
    "peacock": "peacock",
    "discovery": "discovery",
    "discoveryplus": "discovery",
    "vudu": "fandango",
    "fandango": "fandango",
    "youtube": "youtube",
}

# TVmaze network / webChannel names mapped to Tellypad service IDs.
TVMAZE_SERVICES: dict[str, str] = {
    "bbc one": "iplayer",
    "bbc two": "iplayer",
    "bbc three": "iplayer",
    "bbc four": "iplayer",
    "bbc iplayer": "iplayer",
    "itv1": "itvx",
    "itv": "itvx",
    "itvx": "itvx",
    "channel 4": "channel4",
    "dave": "u",
    "channel 5": "channel5",
    "5": "channel5",
    "netflix": "netflix",
    "disney+": "disney",
    "apple tv": "appletv",
    "apple tv+": "appletv",
    "prime video": "prime",
    "amazon prime video": "prime",
    "hulu": "hulu",
    "hbo": "hbomax",
    "max": "hbomax",
    "hbo max": "hbomax",
    "peacock": "peacock",
    "pbs": "pbs",
    "crunchyroll": "crunchyroll",
    "abc": "iview",
    "abc tv": "iview",
    "abc kids": "iview",
    "abc iview": "iview",
    "sbs": "sbs",
    "sbs on demand": "sbs",
    "stan": "stan",
    "tvnz 1": "tvnz",
    "tvnz 2": "tvnz",
    "tvnz+": "tvnz",
    "tvnz ondemand": "tvnz",
    "das erste": "ard",
    "ard": "ard",
    "zdf": "zdf",
    "orf 1": "orfon",
    "orf eins": "orfon",
    "orf 2": "orfon",
}

ADS_SUFFIX_RE = re.compile(r"\s+(basic\s+|standard\s+|free\s+)?with ads$")


@dataclass(frozen=True)
class BenchmarkTitle:
    country: str
    tmdb_id: str
    imdb_id: str
    wikidata_id: str
    title: str
    expected_service: str

    @property
    def media_type(self) -> str:
        return self.tmdb_id.split("/", 1)[0]


# Curated 60-entry benchmark across Tellypad's 6 target countries (GB, US, AU, NZ, DE, AT),
# mixing global originals and local public-broadcaster flagship shows plus films.
BENCHMARK: tuple[BenchmarkTitle, ...] = (
    # GB (12)
    BenchmarkTitle("GB", "tv/57243", "tt0436992", "Q39243484", "Doctor Who", "iplayer"),
    BenchmarkTitle("GB", "tv/43982", "tt2303687", "Q6553279", "Line of Duty", "iplayer"),
    BenchmarkTitle("GB", "tv/63404", "tt4934214", "Q20899617", "Taskmaster", "channel4"),
    BenchmarkTitle("GB", "tv/39185", "tt1693592", "Q4336346", "Vera", "itvx"),
    BenchmarkTitle("GB", "tv/108255", "tt10590066", "Q86753160", "All Creatures Great and Small", "channel5"),
    BenchmarkTitle("GB", "tv/66732", "tt4574334", "Q19798734", "Stranger Things", "netflix"),
    BenchmarkTitle("GB", "tv/136315", "tt14452776", "Q112761982", "The Bear", "disney"),
    BenchmarkTitle("GB", "tv/95480", "tt5875444", "Q104880809", "Slow Horses", "appletv"),
    BenchmarkTitle("GB", "tv/76479", "tt1190634", "Q48796994", "The Boys", "prime"),
    BenchmarkTitle("GB", "tv/1429", "tt2560140", "Q22126305", "Attack on Titan", "crunchyroll"),
    BenchmarkTitle("GB", "movie/661374", "tt11564570", "Q84712797", "Glass Onion", "netflix"),
    BenchmarkTitle("GB", "movie/965150", "tt19770238", "Q111668106", "Aftersun", "mubi"),
    # US (12)
    BenchmarkTitle("US", "tv/66732", "tt4574334", "Q19798734", "Stranger Things", "netflix"),
    BenchmarkTitle("US", "tv/136315", "tt14452776", "Q112761982", "The Bear", "hulu"),
    BenchmarkTitle("US", "tv/83867", "tt9253284", "Q60462338", "Andor", "disney"),
    BenchmarkTitle("US", "tv/95396", "tt11280740", "Q101096725", "Severance", "appletv"),
    BenchmarkTitle("US", "tv/76479", "tt1190634", "Q48796994", "The Boys", "prime"),
    BenchmarkTitle("US", "tv/100088", "tt3581920", "Q87131973", "The Last of Us", "hbomax"),
    BenchmarkTitle("US", "tv/120998", "tt14269590", "Q111944613", "Poker Face", "peacock"),
    BenchmarkTitle("US", "tv/103516", "tt12327578", "Q94527193", "Star Trek: Strange New Worlds", "paramount-us"),
    BenchmarkTitle("US", "tv/108255", "tt10590066", "Q86753160", "All Creatures Great and Small", "pbs"),
    BenchmarkTitle("US", "tv/1429", "tt2560140", "Q22126305", "Attack on Titan", "crunchyroll"),
    BenchmarkTitle("US", "movie/661374", "tt11564570", "Q84712797", "Glass Onion", "netflix"),
    BenchmarkTitle("US", "movie/776503", "tt10366460", "Q104686893", "CODA", "appletv"),
    # AU (10)
    BenchmarkTitle("AU", "tv/82728", "tt7678620", "Q39071378", "Bluey", "iview"),
    BenchmarkTitle("AU", "tv/121040", "tt13353168", "Q106253458", "Fisk", "iview"),
    BenchmarkTitle("AU", "tv/223418", "tt27371519", "Q117751588", "Alone Australia", "sbs"),
    BenchmarkTitle("AU", "tv/115639", "tt13751472", "Q104901816", "Bump", "stan"),
    BenchmarkTitle("AU", "tv/66732", "tt4574334", "Q19798734", "Stranger Things", "netflix"),
    BenchmarkTitle("AU", "tv/136315", "tt14452776", "Q112761982", "The Bear", "disney"),
    BenchmarkTitle("AU", "tv/95480", "tt5875444", "Q104880809", "Slow Horses", "appletv"),
    BenchmarkTitle("AU", "tv/76479", "tt1190634", "Q48796994", "The Boys", "prime"),
    BenchmarkTitle("AU", "movie/661374", "tt11564570", "Q84712797", "Glass Onion", "netflix"),
    BenchmarkTitle("AU", "movie/776503", "tt10366460", "Q104686893", "CODA", "appletv"),
    # NZ (8)
    BenchmarkTitle("NZ", "tv/4504", "tt0098911", "Q494202", "Shortland Street", "tvnz"),
    BenchmarkTitle("NZ", "tv/61565", "tt3640276", "Q17462701", "The Brokenwood Mysteries", "tvnz"),
    BenchmarkTitle("NZ", "tv/80475", "tt6109562", "Q55985712", "Wellington Paranormal", "tvnz"),
    BenchmarkTitle("NZ", "tv/66732", "tt4574334", "Q19798734", "Stranger Things", "netflix"),
    BenchmarkTitle("NZ", "tv/136315", "tt14452776", "Q112761982", "The Bear", "disney"),
    BenchmarkTitle("NZ", "tv/95480", "tt5875444", "Q104880809", "Slow Horses", "appletv"),
    BenchmarkTitle("NZ", "tv/76479", "tt1190634", "Q48796994", "The Boys", "prime"),
    BenchmarkTitle("NZ", "movie/776503", "tt10366460", "Q104686893", "CODA", "appletv"),
    # DE (10)
    BenchmarkTitle("DE", "tv/3034", "tt0806910", "Q689438", "Tatort", "ard"),
    BenchmarkTitle("DE", "tv/66980", "tt4378376", "Q22998408", "Babylon Berlin", "ard"),
    BenchmarkTitle("DE", "tv/70523", "tt5753856", "Q28443710", "Dark", "netflix"),
    BenchmarkTitle("DE", "tv/136315", "tt14452776", "Q112761982", "The Bear", "disney"),
    BenchmarkTitle("DE", "tv/95480", "tt5875444", "Q104880809", "Slow Horses", "appletv"),
    BenchmarkTitle("DE", "tv/76479", "tt1190634", "Q48796994", "The Boys", "prime"),
    BenchmarkTitle("DE", "tv/79917", "tt3083012", "Q17521497", "Bares für Rares", "zdf"),
    BenchmarkTitle("DE", "tv/1429", "tt2560140", "Q22126305", "Attack on Titan", "crunchyroll"),
    BenchmarkTitle("DE", "movie/49046", "tt1016150", "Q108837349", "All Quiet on the Western Front", "netflix"),
    BenchmarkTitle("DE", "movie/776503", "tt10366460", "Q104686893", "CODA", "appletv"),
    # AT (8)
    BenchmarkTitle("AT", "tv/61945", "tt4352342", "Q19311013", "Vorstadtweiber", "orfon"),
    BenchmarkTitle("AT", "tv/41349", "tt0461004", "Q873220", "SOKO Donau", "orfon"),
    BenchmarkTitle("AT", "tv/70523", "tt5753856", "Q28443710", "Dark", "netflix"),
    BenchmarkTitle("AT", "tv/136315", "tt14452776", "Q112761982", "The Bear", "disney"),
    BenchmarkTitle("AT", "tv/95480", "tt5875444", "Q104880809", "Slow Horses", "appletv"),
    BenchmarkTitle("AT", "tv/76479", "tt1190634", "Q48796994", "The Boys", "prime"),
    BenchmarkTitle("AT", "movie/49046", "tt1016150", "Q108837349", "All Quiet on the Western Front", "netflix"),
    BenchmarkTitle("AT", "movie/776503", "tt10366460", "Q104686893", "CODA", "appletv"),
)


def normalize_provider(name: str) -> str:
    return ADS_SUFFIX_RE.sub("", name.strip().lower())


def map_tmdb_provider(provider_name: str, country: str) -> list[str]:
    """Maps a TMDB provider_name in country to canonical Tellypad Service IDs."""
    normalized = normalize_provider(provider_name)
    country_upper = country.strip().upper()
    out: list[str] = []
    for service_id, names in TMDB_PROVIDERS.items():
        if normalized not in names:
            continue
        if service_id == "paramount-us" and country_upper != "US":
            continue
        if service_id == "paramount-intl" and country_upper == "US":
            continue
        if service_id == "joyn" and country_upper == "AT":
            continue
        if service_id == "joyn-at" and country_upper != "AT":
            continue
        out.append(service_id)
    return out


def map_streaming_api_service(api_service_id: str, country: str) -> str | None:
    """Maps a Streaming Availability API v4 service ID in country to a Tellypad Service ID."""
    low = api_service_id.strip().lower()
    country_upper = country.strip().upper()
    if low in ("paramount", "paramountplus"):
        return "paramount-us" if country_upper == "US" else "paramount-intl"
    if low == "joyn":
        return "joyn-at" if country_upper == "AT" else "joyn"
    return STREAMING_API_SERVICES.get(low)


def map_tvmaze_channel(name: str | None, country: str) -> str | None:
    """Maps a TVmaze network or webChannel name to a Tellypad Service ID."""
    if not name:
        return None
    low = name.strip().lower()
    if low == "paramount+":
        return "paramount-us" if country.strip().upper() == "US" else "paramount-intl"
    return TVMAZE_SERVICES.get(low)


def parse_wikidata_services(entity: dict) -> set[str]:
    """Returns canonical Service IDs that have a non-deprecated direct-link claim on entity."""
    claims = entity.get("claims")
    if not isinstance(claims, dict):
        return set()
    services: set[str] = set()
    for prop, service_id in WIKIDATA_PROPERTIES.items():
        statements = claims.get(prop)
        if not isinstance(statements, list):
            continue
        for stmt in statements:
            if not isinstance(stmt, dict) or stmt.get("rank") == "deprecated":
                continue
            value = ((stmt.get("mainsnak") or {}).get("datavalue") or {}).get("value")
            if isinstance(value, str) and value.strip():
                if prop == "P8298" and not HBO_MAX_UUID_RE.match(value.strip()):
                    continue
                services.add(service_id)
                break
    return services


def parse_tmdb_country_services(providers_payload: dict, country: str) -> set[str]:
    """Returns canonical Service IDs with an included (flatrate/free/ads) offer in country."""
    results = providers_payload.get("results")
    if not isinstance(results, dict):
        return set()
    entry = results.get(country.strip().upper())
    if not isinstance(entry, dict):
        return set()
    found: set[str] = set()
    for bucket in ("flatrate", "free", "ads"):
        items = entry.get(bucket)
        if not isinstance(items, list):
            continue
        for item in items:
            if not isinstance(item, dict):
                continue
            name = item.get("provider_name")
            if isinstance(name, str) and name.strip():
                found.update(map_tmdb_provider(name, country))
    return found


def parse_streaming_api_country_services(show_payload: dict, country: str) -> tuple[set[str], set[str]]:
    """Returns (included_services, direct_link_services) for country from a /v4/shows/{id} payload."""
    options_by_country = show_payload.get("streamingOptions")
    if not isinstance(options_by_country, dict):
        return set(), set()
    entries = options_by_country.get(country.strip().lower())
    if not isinstance(entries, list):
        return set(), set()
    services: set[str] = set()
    linked: set[str] = set()
    for item in entries:
        if not isinstance(item, dict):
            continue
        offer_type = (item.get("type") or "").strip().lower()
        if offer_type not in ("subscription", "free"):
            continue
        svc = item.get("service")
        api_id = svc.get("id") if isinstance(svc, dict) else None
        if not isinstance(api_id, str):
            continue
        mapped = map_streaming_api_service(api_id, country)
        if not mapped:
            continue
        services.add(mapped)
        raw_link = item.get("link") or item.get("videoLink")
        if isinstance(raw_link, str) and raw_link.strip().startswith("https://"):
            linked.add(mapped)
    return services, linked


FetchJson = Callable[[str, dict[str, str]], dict | None]
VALID_SOURCES: tuple[str, ...] = ("tmdb", "streaming", "wikidata", "tvmaze")
DEFAULT_HOST_INTERVALS: dict[str, float] = {
    "api.themoviedb.org": 0.25,
    "api.movieofthenight.com": 0.65,
    "www.wikidata.org": 0.30,
    "api.tvmaze.com": 0.60,
}


def paced_fetch_json(
    fetch: FetchJson | None = None,
    min_intervals: dict[str, float] | None = None,
    clock: Callable[[], float] = time.monotonic,
    sleep: Callable[[float], None] = time.sleep,
) -> FetchJson:
    """Wraps fetch so consecutive requests to the same host respect a minimum interval."""
    base_fetch = http_fetch_json if fetch is None else fetch
    intervals = DEFAULT_HOST_INTERVALS if min_intervals is None else min_intervals
    last_call: dict[str, float] = {}

    def wrapped(url: str, headers: dict[str, str]) -> dict | None:
        host = urllib.parse.urlsplit(url).netloc
        gap = intervals.get(host, 0.0)
        if gap > 0.0 and host in last_call:
            wait = gap - (clock() - last_call[host])
            if wait > 0.0:
                sleep(wait)
        last_call[host] = clock()
        return base_fetch(url, headers)

    return wrapped


def http_fetch_json(url: str, headers: dict[str, str]) -> dict | None:
    req_headers = {"User-Agent": USER_AGENT, "Accept": "application/json", **headers}
    req = urllib.request.Request(url, headers=req_headers)
    host = urllib.parse.urlsplit(url).netloc
    try:
        with urllib.request.urlopen(req, timeout=DEFAULT_TIMEOUT_SECONDS) as resp:
            return json.loads(resp.read().decode("utf-8"))
    except urllib.error.HTTPError as err:
        if err.code == 404:
            return None
        raise RuntimeError(f"HTTP {err.code} from {host}") from None
    except urllib.error.URLError as err:
        raise RuntimeError(f"Network error talking to {host}: {err.reason}") from None
    except (json.JSONDecodeError, UnicodeDecodeError):
        raise RuntimeError(f"Invalid JSON response from {host}") from None


def evaluate_wikidata(entries: Iterable[BenchmarkTitle], fetch: FetchJson) -> dict[tuple[str, str], tuple[bool, set[str]]]:
    """Fetches Wikidata claims in batches of 50 QIDs; returns (country, tmdb_id) -> (found, services)."""
    entries_list = list(entries)
    qids = sorted({e.wikidata_id for e in entries_list})
    entities: dict[str, dict] = {}
    for start in range(0, len(qids), 50):
        batch = qids[start : start + 50]
        url = "https://www.wikidata.org/w/api.php?" + urllib.parse.urlencode(
            {"action": "wbgetentities", "ids": "|".join(batch), "props": "claims", "format": "json"}
        )
        payload = fetch(url, {}) or {}
        raw = payload.get("entities")
        if isinstance(raw, dict):
            entities.update({k: v for k, v in raw.items() if isinstance(v, dict) and "missing" not in v})

    results: dict[tuple[str, str], tuple[bool, set[str]]] = {}
    for entry in entries_list:
        entity = entities.get(entry.wikidata_id)
        if entity is None:
            results[(entry.country, entry.tmdb_id)] = (False, set())
        else:
            results[(entry.country, entry.tmdb_id)] = (True, parse_wikidata_services(entity))
    return results


def evaluate_tvmaze(entries: Iterable[BenchmarkTitle], fetch: FetchJson) -> dict[tuple[str, str], tuple[bool, set[str]]]:
    """Looks up TV shows on TVmaze by IMDb ID (movies are unsupported by TVmaze)."""
    entries_list = list(entries)
    by_imdb: dict[str, dict | None] = {}
    for entry in entries_list:
        if entry.media_type != "tv" or entry.imdb_id in by_imdb:
            continue
        url = "https://api.tvmaze.com/lookup/shows?" + urllib.parse.urlencode({"imdb": entry.imdb_id})
        by_imdb[entry.imdb_id] = fetch(url, {})

    results: dict[tuple[str, str], tuple[bool, set[str]]] = {}
    for entry in entries_list:
        if entry.media_type != "tv":
            results[(entry.country, entry.tmdb_id)] = (False, set())
            continue
        show = by_imdb.get(entry.imdb_id)
        if not isinstance(show, dict):
            results[(entry.country, entry.tmdb_id)] = (False, set())
            continue
        services: set[str] = set()
        for field in ("network", "webChannel"):
            channel = show.get(field)
            if isinstance(channel, dict):
                mapped = map_tvmaze_channel(channel.get("name"), entry.country)
                if mapped:
                    services.add(mapped)
        results[(entry.country, entry.tmdb_id)] = (True, services)
    return results


def _tmdb_request(path: str, params: dict[str, str], key: str, fetch: FetchJson) -> dict | None:
    headers: dict[str, str] = {}
    query = dict(params)
    if len(key) > 64:
        headers["Authorization"] = f"Bearer {key}"
    else:
        query["api_key"] = key
    url = f"https://api.themoviedb.org/3/{path}"
    if query:
        url += "?" + urllib.parse.urlencode(query)
    return fetch(url, headers)


def evaluate_tmdb(entries: Iterable[BenchmarkTitle], key: str, fetch: FetchJson) -> dict[tuple[str, str], tuple[bool, set[str]]]:
    """Searches TMDB by title, verifies the target tmdb_id is found, and checks /watch/providers."""
    entries_list = list(entries)
    search_found: dict[tuple[str, str], bool] = {}
    providers_by_id: dict[str, dict] = {}
    for entry in entries_list:
        search_key = (entry.title, entry.tmdb_id)
        if search_key not in search_found:
            media_type, raw_id = entry.tmdb_id.split("/", 1)
            payload = _tmdb_request(f"search/{media_type}", {"query": entry.title, "include_adult": "false"}, key, fetch) or {}
            hits = payload.get("results") if isinstance(payload, dict) else []
            found = any(isinstance(h, dict) and str(h.get("id")) == raw_id for h in (hits or []))
            search_found[search_key] = found
        if search_found[search_key] and entry.tmdb_id not in providers_by_id:
            providers_by_id[entry.tmdb_id] = _tmdb_request(f"{entry.tmdb_id}/watch/providers", {}, key, fetch) or {}

    results: dict[tuple[str, str], tuple[bool, set[str]]] = {}
    for entry in entries_list:
        found = search_found[(entry.title, entry.tmdb_id)]
        if not found:
            results[(entry.country, entry.tmdb_id)] = (False, set())
        else:
            services = parse_tmdb_country_services(providers_by_id.get(entry.tmdb_id, {}), entry.country)
            results[(entry.country, entry.tmdb_id)] = (True, services)
    return results


def evaluate_streaming_api(
    entries: Iterable[BenchmarkTitle],
    key: str,
    fetch: FetchJson,
) -> dict[tuple[str, str], tuple[bool, set[str], set[str]]]:
    """Queries Movie of the Night Streaming Availability API v4 by TMDB ID."""
    entries_list = list(entries)
    by_tmdb: dict[str, dict | None] = {}
    headers = {"X-API-Key": key}
    for entry in entries_list:
        if entry.tmdb_id not in by_tmdb:
            url = f"https://api.movieofthenight.com/v4/shows/{entry.tmdb_id}?series_granularity=show"
            by_tmdb[entry.tmdb_id] = fetch(url, headers)

    results: dict[tuple[str, str], tuple[bool, set[str], set[str]]] = {}
    for entry in entries_list:
        payload = by_tmdb.get(entry.tmdb_id)
        if not isinstance(payload, dict):
            results[(entry.country, entry.tmdb_id)] = (False, set(), set())
        else:
            services, linked = parse_streaming_api_country_services(payload, entry.country)
            results[(entry.country, entry.tmdb_id)] = (True, services, linked)
    return results


def summarize(
    entries: list[BenchmarkTitle],
    sources: dict[str, dict[tuple[str, str], tuple]],
) -> dict:
    """Aggregates per-country and total counts for each evaluated source."""
    countries = list(dict.fromkeys(e.country for e in entries))
    summary: dict[str, dict] = {}
    for country in countries:
        c_entries = [e for e in entries if e.country == country]
        row: dict[str, object] = {"total": len(c_entries), "sources": {}}
        for source_name, results in sources.items():
            found = 0
            right_service = 0
            supported_total = 0
            supported_right = 0
            direct_link = 0
            for entry in c_entries:
                rec = results[(entry.country, entry.tmdb_id)]
                is_found = bool(rec[0])
                svcs = rec[1]
                if is_found:
                    found += 1
                if entry.expected_service in svcs:
                    right_service += 1
                if source_name == "wikidata" and entry.expected_service in WIKIDATA_SUPPORTED_SERVICES:
                    supported_total += 1
                    if entry.expected_service in svcs:
                        supported_right += 1
                if len(rec) > 2 and entry.expected_service in rec[2]:
                    direct_link += 1
            metrics: dict[str, int] = {"found": found, "right_service": right_service}
            if source_name == "wikidata":
                metrics["supported_total"] = supported_total
                metrics["supported_right"] = supported_right
            if source_name == "streaming":
                metrics["direct_link"] = direct_link
            row["sources"][source_name] = metrics  # type: ignore[index]
        summary[country] = row

    totals: dict[str, object] = {"total": len(entries), "sources": {}}
    for source_name in sources:
        agg: dict[str, int] = {
            "found": sum(summary[c]["sources"][source_name]["found"] for c in countries),
            "right_service": sum(summary[c]["sources"][source_name]["right_service"] for c in countries),
        }
        if source_name == "wikidata":
            agg["supported_total"] = sum(summary[c]["sources"][source_name]["supported_total"] for c in countries)
            agg["supported_right"] = sum(summary[c]["sources"][source_name]["supported_right"] for c in countries)
        if source_name == "streaming":
            agg["direct_link"] = sum(summary[c]["sources"][source_name]["direct_link"] for c in countries)
        totals["sources"][source_name] = agg  # type: ignore[index]
    return {"countries": summary, "totals": totals}


def format_markdown(report: dict, skipped: list[str]) -> str:
    source_names = list(report["totals"]["sources"].keys())
    headers = ["Country", "Titles"]
    for src in source_names:
        if src == "tmdb":
            headers += ["TMDB found", "TMDB right service"]
        elif src == "streaming":
            headers += ["Streaming API found", "Streaming API right (direct)"]
        elif src == "wikidata":
            headers += ["Wikidata QID", f"Wikidata direct link (all / {len(WIKIDATA_SUPPORTED_SERVICES)} supported)"]
        elif src == "tvmaze":
            headers += ["TVmaze found", "TVmaze right service"]

    lines = [
        "| " + " | ".join(headers) + " |",
        "| " + " | ".join(["---"] * len(headers)) + " |",
    ]

    def fmt_row(label: str, row: dict) -> str:
        n = row["total"]
        cells = [label, str(n)]
        for src in source_names:
            m = row["sources"][src]
            pct_f = round(100 * m["found"] / n) if n else 0
            pct_r = round(100 * m["right_service"] / n) if n else 0
            if src == "wikidata":
                st = m["supported_total"]
                sr = m["supported_right"]
                pct_s = round(100 * sr / st) if st else 0
                cells += [f"{m['found']}/{n} ({pct_f}%)", f"{m['right_service']}/{n} ({pct_r}%) / {sr}/{st} ({pct_s}%)"]
            elif src == "streaming":
                dl = m["direct_link"]
                cells += [f"{m['found']}/{n} ({pct_f}%)", f"{m['right_service']}/{n} ({pct_r}%, {dl} linked)"]
            else:
                cells += [f"{m['found']}/{n} ({pct_f}%)", f"{m['right_service']}/{n} ({pct_r}%)"]
        return "| " + " | ".join(cells) + " |"

    for country, row in report["countries"].items():
        lines.append(fmt_row(country, row))
    lines.append(fmt_row("**Total**", report["totals"]))
    if skipped:
        lines.append("")
        lines.append("Skipped (set env var to include): " + ", ".join(skipped))
    return "\n".join(lines)


def run(
    countries: list[str] | None = None,
    requested_sources: list[str] | None = None,
    tmdb_key: str | None = None,
    streaming_key: str | None = None,
    fetch: FetchJson = http_fetch_json,
) -> tuple[dict, list[str]]:
    entries = list(BENCHMARK)
    if countries:
        wanted = {c.strip().upper() for c in countries if c.strip()}
        entries = [e for e in entries if e.country in wanted]
        if not entries:
            raise ValueError(f"No benchmark titles match countries: {', '.join(sorted(wanted))}")

    selected = list(VALID_SOURCES) if requested_sources is None else requested_sources
    unknown = [s for s in selected if s not in VALID_SOURCES]
    if unknown:
        raise ValueError(f"Unknown sources: {', '.join(unknown)} (choose from {', '.join(VALID_SOURCES)})")

    results: dict[str, dict[tuple[str, str], tuple]] = {}
    skipped: list[str] = []

    if "tmdb" in selected:
        if tmdb_key:
            results["tmdb"] = evaluate_tmdb(entries, tmdb_key, fetch)
        else:
            skipped.append("TMDB (TMDB_API_KEY)")
    if "streaming" in selected:
        if streaming_key:
            results["streaming"] = evaluate_streaming_api(entries, streaming_key, fetch)
        else:
            skipped.append("Streaming Availability API (STREAMING_AVAILABILITY_API_KEY)")
    if "wikidata" in selected:
        results["wikidata"] = evaluate_wikidata(entries, fetch)
    if "tvmaze" in selected:
        results["tvmaze"] = evaluate_tvmaze(entries, fetch)

    return summarize(entries, results), skipped


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--countries", help="Comma-separated ISO country codes (default: all 6)")
    parser.add_argument("--sources", help="Comma-separated sources: tmdb,streaming,wikidata,tvmaze")
    parser.add_argument("--json", action="store_true", help="Output JSON instead of a Markdown table")
    args = parser.parse_args(argv)

    countries = args.countries.split(",") if args.countries else None
    sources = [s.strip().lower() for s in args.sources.split(",") if s.strip()] if args.sources else None
    try:
        report, skipped = run(
            countries=countries,
            requested_sources=sources,
            tmdb_key=os.environ.get("TMDB_API_KEY", "").strip() or None,
            streaming_key=os.environ.get("STREAMING_AVAILABILITY_API_KEY", "").strip() or None,
            fetch=paced_fetch_json(),
        )
    except (ValueError, RuntimeError) as err:
        print(f"error: {err}", file=sys.stderr)
        return 1
    if args.json:
        print(json.dumps({"report": report, "skipped": skipped}, indent=2))
    else:
        print(format_markdown(report, skipped))
    return 0


if __name__ == "__main__":
    sys.exit(main())
