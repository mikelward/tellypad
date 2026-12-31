#!/usr/bin/env python3
"""Tests measure_coverage.py offline with fixture payloads.

Standard library only. Run it directly: python3 scripts/measure_coverage_test.py
"""

import re
import sys
import unittest
import urllib.parse

sys.dont_write_bytecode = True
import measure_coverage as mc  # noqa: E402


class BenchmarkIntegrityTest(unittest.TestCase):
    def test_benchmark_covers_all_six_countries_with_valid_unique_ids(self):
        countries = {e.country for e in mc.BENCHMARK}
        self.assertEqual(countries, {"GB", "US", "AU", "NZ", "DE", "AT"})
        seen: set[tuple[str, str]] = set()
        for entry in mc.BENCHMARK:
            key = (entry.country, entry.tmdb_id)
            self.assertNotIn(key, seen, f"Duplicate benchmark entry {key}")
            seen.add(key)
            self.assertRegex(entry.tmdb_id, r"^(movie|tv)/[0-9]+$")
            self.assertRegex(entry.imdb_id, r"^tt[0-9]+$")
            self.assertRegex(entry.wikidata_id, r"^Q[1-9][0-9]*$")
            self.assertIn(entry.expected_service, mc.TMDB_PROVIDERS)


class MappingTest(unittest.TestCase):
    def test_maps_tmdb_providers_with_ads_and_country_splits(self):
        self.assertEqual(mc.map_tmdb_provider("Netflix Standard with Ads", "GB"), ["netflix"])
        self.assertEqual(mc.map_tmdb_provider("Paramount Plus", "US"), ["paramount-us"])
        self.assertEqual(mc.map_tmdb_provider("Paramount Plus", "GB"), ["paramount-intl"])
        self.assertEqual(mc.map_tmdb_provider("Joyn", "AT"), ["joyn-at"])
        self.assertEqual(mc.map_tmdb_provider("Joyn", "DE"), ["joyn"])
        self.assertEqual(mc.map_tmdb_provider("Thirteen", "US"), ["pbs"])
        self.assertEqual(mc.map_tmdb_provider("WETA+", "US"), ["pbs"])
        self.assertEqual(mc.map_tmdb_provider("KQED", "US"), ["pbs"])
        self.assertEqual(mc.map_tmdb_provider("PBS Kids", "US"), ["pbskids"])

    def test_maps_streaming_api_and_tvmaze_services(self):
        self.assertEqual(mc.map_streaming_api_service("all4", "GB"), "channel4")
        self.assertEqual(mc.map_streaming_api_service("paramount", "US"), "paramount-us")
        self.assertEqual(mc.map_streaming_api_service("paramount", "GB"), "paramount-intl")
        self.assertEqual(mc.map_streaming_api_service("joyn", "AT"), "joyn-at")
        self.assertEqual(mc.map_tvmaze_channel("BBC One", "GB"), "iplayer")
        self.assertEqual(mc.map_tvmaze_channel("Paramount+", "US"), "paramount-us")
        self.assertIsNone(mc.map_tvmaze_channel("Unknown Network", "GB"))

    def test_wikidata_parser_ignores_deprecated_claims(self):
        entity = {
            "claims": {
                "P1874": [{"rank": "deprecated", "mainsnak": {"datavalue": {"value": "80057281"}}}],
                "P9751": [{"rank": "normal", "mainsnak": {"datavalue": {"value": "umc.cmc.123"}}}],
                "P8298": [
                    {"rank": "normal", "mainsnak": {"datavalue": {"value": "feature/urn:hbo:feature:dead"}}},
                    {"rank": "normal", "mainsnak": {"datavalue": {"value": "show/9ec0e921-f78f-42e9-a461-5237794afd78"}}},
                ],
                "P7760": [{"rank": "normal", "mainsnak": {"datavalue": {"value": "391453"}}}],
                "P7334": [{"rank": "normal", "mainsnak": {"datavalue": {"value": "12422"}}}],
            }
        }
        self.assertEqual(mc.parse_wikidata_services(entity), {"appletv", "hbomax", "tubi", "fandango"})
        legacy_only = {"claims": {"P8298": [{"rank": "normal", "mainsnak": {"datavalue": {"value": "feature/urn:hbo:feature:dead"}}}]}}
        self.assertEqual(mc.parse_wikidata_services(legacy_only), set())


class OfflineEvaluationTest(unittest.TestCase):
    def test_evaluates_all_four_sources_and_formats_markdown(self):
        def fake_fetch(url: str, headers: dict[str, str]) -> dict | None:
            parsed = urllib.parse.urlsplit(url)
            qs = urllib.parse.parse_qs(parsed.query)
            if parsed.netloc == "www.wikidata.org":
                ids = qs["ids"][0].split("|")
                entities = {}
                for qid in ids:
                    if qid == "Q39243484":  # Doctor Who
                        entities[qid] = {"claims": {"P827": [{"rank": "normal", "mainsnak": {"datavalue": {"value": "b006q2x0"}}}]}}
                    elif qid == "Q19798734":  # Stranger Things
                        entities[qid] = {"claims": {"P1874": [{"rank": "normal", "mainsnak": {"datavalue": {"value": "80057281"}}}]}}
                    else:
                        entities[qid] = {"claims": {}}
                return {"entities": entities}
            if parsed.netloc == "api.tvmaze.com":
                imdb = qs["imdb"][0]
                if imdb == "tt0436992":
                    return {"network": {"name": "BBC One"}, "webChannel": None}
                if imdb == "tt4574334":
                    return {"network": None, "webChannel": {"name": "Netflix"}}
                return None
            if parsed.netloc == "api.themoviedb.org":
                if parsed.path == "/3/search/tv":
                    q = qs["query"][0]
                    if q == "Doctor Who":
                        return {"results": [{"id": 57243}]}
                    if q == "Stranger Things":
                        return {"results": [{"id": 66732}]}
                    return {"results": []}
                if parsed.path == "/3/search/movie":
                    return {"results": []}
                if parsed.path == "/3/tv/57243/watch/providers":
                    return {"results": {"GB": {"free": [{"provider_name": "BBC iPlayer"}]}}}
                if parsed.path == "/3/tv/66732/watch/providers":
                    return {"results": {"GB": {"flatrate": [{"provider_name": "Netflix Standard with Ads"}]}}}
                return {"results": {}}
            if parsed.netloc == "api.movieofthenight.com":
                self.assertEqual(headers.get("X-API-Key"), "test-sa-key")
                self.assertEqual(qs.get("series_granularity"), ["show"])
                if parsed.path.endswith("/tv/57243"):
                    return {
                        "streamingOptions": {
                            "gb": [
                                {"type": "free", "service": {"id": "iplayer"}, "link": "https://www.bbc.co.uk/iplayer/episodes/b006q2x0"},
                                {"type": "buy", "service": {"id": "apple"}, "link": "https://tv.apple.com/show/example"},
                            ]
                        }
                    }
                return None
            raise AssertionError(f"Unexpected URL: {url}")

        report, skipped = mc.run(
            countries=["GB"],
            tmdb_key="test-tmdb-key",
            streaming_key="test-sa-key",
            fetch=fake_fetch,
        )
        self.assertEqual(skipped, [])
        gb = report["countries"]["GB"]
        self.assertEqual(gb["total"], 12)
        self.assertEqual(gb["sources"]["tmdb"], {"found": 2, "right_service": 2})
        self.assertEqual(gb["sources"]["streaming"], {"found": 1, "right_service": 1, "direct_link": 1})
        self.assertEqual(gb["sources"]["wikidata"]["found"], 12)
        self.assertEqual(gb["sources"]["wikidata"]["right_service"], 2)
        self.assertEqual(gb["sources"]["wikidata"]["supported_total"], 9)
        self.assertEqual(gb["sources"]["wikidata"]["supported_right"], 2)
        self.assertEqual(gb["sources"]["tvmaze"], {"found": 2, "right_service": 2})

        table = mc.format_markdown(report, skipped)
        self.assertIn("| GB | 12 |", table)
        self.assertIn("| **Total** | 12 |", table)
        self.assertIn("1/12 (8%, 1 linked)", table)

    def test_excludes_rent_and_buy_only_offers_from_right_service(self):
        tmdb_payload = {"results": {"US": {"buy": [{"provider_name": "Apple TV"}], "flatrate": [{"provider_name": "HBO Max"}]}}}
        self.assertEqual(mc.parse_tmdb_country_services(tmdb_payload, "US"), {"hbomax"})

        sa_payload = {
            "streamingOptions": {
                "us": [
                    {"type": "rent", "service": {"id": "apple"}, "link": "https://tv.apple.com/movie/example"},
                    {"type": "subscription", "service": {"id": "hbo"}, "link": "https://play.max.com/show/example"},
                ]
            }
        }
        self.assertEqual(mc.parse_streaming_api_country_services(sa_payload, "US"), ({"hbomax"}, {"hbomax"}))

    def test_rejects_unknown_source_names(self):
        with self.assertRaises(ValueError):
            mc.run(countries=["GB"], requested_sources=["bogus"], fetch=lambda _u, _h: None)

    def test_paced_fetch_enforces_per_host_minimum_interval(self):
        now = [10.0]
        slept: list[float] = []

        def fake_sleep(seconds: float) -> None:
            slept.append(round(seconds, 3))
            now[0] += seconds

        fetch = mc.paced_fetch_json(
            fetch=lambda _u, _h: {"ok": True},
            min_intervals={"api.movieofthenight.com": 0.65, "api.themoviedb.org": 0.25},
            clock=lambda: now[0],
            sleep=fake_sleep,
        )
        fetch("https://api.movieofthenight.com/v4/shows/tv/1", {})
        now[0] += 0.20
        fetch("https://api.movieofthenight.com/v4/shows/tv/2", {})
        fetch("https://api.themoviedb.org/3/search/tv?query=a", {})
        self.assertEqual(slept, [0.45])

    def test_skips_keyed_sources_cleanly_when_keys_are_absent(self):
        def fake_fetch(url: str, headers: dict[str, str]) -> dict | None:
            parsed = urllib.parse.urlsplit(url)
            if parsed.netloc == "www.wikidata.org":
                return {"entities": {}}
            if parsed.netloc == "api.tvmaze.com":
                return None
            raise AssertionError(f"Should not call keyed endpoint without key: {url}")

        report, skipped = mc.run(countries=["AT"], fetch=fake_fetch)
        self.assertEqual(skipped, ["TMDB (TMDB_API_KEY)", "Streaming Availability API (STREAMING_AVAILABILITY_API_KEY)"])
        self.assertEqual(sorted(report["totals"]["sources"].keys()), ["tvmaze", "wikidata"])
        md = mc.format_markdown(report, skipped)
        self.assertIn("Skipped (set env var to include):", md)
        self.assertTrue(re.search(r"\| AT \| 8 \|", md))


if __name__ == "__main__":
    unittest.main()
