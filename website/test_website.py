"""Offline tests: python -m unittest"""
import threading
import unittest
import urllib.error
import urllib.request
from concurrent.futures import ThreadPoolExecutor
from datetime import date, datetime, timezone
from unittest import mock

import providers
import server

RSS = b"""<rss xmlns:media="http://search.yahoo.com/mrss/"><channel>
<item><title>A &amp;amp; B &lt;b&gt;bold&lt;/b&gt;</title><link>https://x.test/1</link>
<pubDate>Tue, 29 Dec 2026 10:00:00 -0500</pubDate><media:content url="https://x.test/i.jpg"/></item>
<item><title>Bad link</title><link>javascript:alert(1)</link></item></channel></rss>"""


class ProviderTests(unittest.TestCase):
    def test_every_icon_exists(self):
        for code in [*providers._CODES, None]:
            for is_day in (True, False):
                icon = providers.describe_code(code, is_day)[1]
                self.assertTrue((server.STATIC / "img" / f"{icon}.png").exists(), icon)

    def test_rss(self):
        items = providers.parse_rss(RSS)
        self.assertEqual(len(items), 1)
        self.assertTrue(items[0]["title"].startswith("A & B"))
        self.assertNotIn("<", items[0]["title"])
        self.assertEqual(items[0]["image"], "https://x.test/i.jpg")
        self.assertEqual(items[0]["published"], 1798556400)

    def test_leap_day(self):
        with mock.patch.object(providers, "_fetch_json", return_value={}) as fetch:
            self.assertIsNone(providers.get_last_year_average(1, 2, date(2028, 2, 29)))
        self.assertEqual(str(fetch.call_args[0][1]["start_date"]), "2027-02-25")

    def test_gauges_without_recent_readings_are_skipped(self):
        def features(collection, params):
            if collection == "monitoring-locations":
                return [{"properties": {"id": i}, "geometry": {"coordinates": [-71, 42]}} for i in ("new", "old", "none")]
            now = datetime.now(timezone.utc).isoformat()
            return [{"properties": {"monitoring_location_id": i, "value": "1", "time": t}}
                    for i, t in (("new", now), ("old", "2020-01-01T00:00:00+00:00"))]
        with mock.patch.object(providers, "_features", side_effect=features):
            self.assertEqual([g["id"] for g in providers.find_gauges(42, -71)], ["new"])


class CacheTests(unittest.TestCase):
    def test_serves_last_good_copy_on_failure(self):
        cache = server.Cache()
        cache.get("k", 60, lambda: 1)
        failing = mock.Mock(side_effect=providers.ProviderError("down"))
        self.assertEqual(cache.get("k", 60, failing)["data"], 1)
        failing.assert_not_called()
        stale = cache.get("k", 0, failing)
        self.assertEqual((stale["data"], stale["error"]), (1, "down"))
        with self.assertRaises(providers.ProviderError):
            cache.get("other", 60, failing)


class HttpTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.httpd = server.Server(("127.0.0.1", 0), server.Handler)
        threading.Thread(target=cls.httpd.serve_forever, daemon=True).start()

    @classmethod
    def tearDownClass(cls):
        cls.httpd.shutdown()
        cls.httpd.server_close()

    def status(self, path):
        try:
            with urllib.request.urlopen(f"http://127.0.0.1:{self.httpd.server_port}{path}") as r:
                return r.status
        except urllib.error.HTTPError as e:
            e.close()
            return e.code

    def test_static_and_traversal(self):
        self.assertEqual(self.status("/"), 200)
        for path in ("/../server.py", "/%2e%2e/server.py", "/..%5cserver.py", "/C:/Windows/win.ini", "/%00", "/img"):
            self.assertEqual(self.status(path), 404, path)

    def test_burst_of_connections(self):
        with ThreadPoolExecutor(60) as pool:
            self.assertEqual(set(pool.map(self.status, ["/img/wx_sun_30d.png"] * 300)), {200})

    def test_bad_input_is_rejected(self):
        for path in ("weather", "weather?lat=nan&lon=0&days=7", "weather?lat=1&lon=1&days=99",
                     "geocode?zip=../x", "river?site=x"):
            self.assertEqual(self.status("/api/" + path), 400, path)


if __name__ == "__main__":
    unittest.main()
