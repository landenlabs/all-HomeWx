"""Public, keyless data sources, ported from the Android app's providers.

No web-server code lives here, so it can be reused from a cron job or another framework.
"""
import html
import json
import math
import re
import urllib.error
import urllib.parse
import urllib.request
import xml.etree.ElementTree as ET
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime, timedelta, timezone
from email.utils import parsedate_to_datetime

USER_AGENT = "Mozilla/5.0 (compatible; weather-dashboard/1.0)"
TIMEOUT_SECONDS = 20

FORECAST_URL = "https://api.open-meteo.com/v1/forecast"
ARCHIVE_URL = "https://archive-api.open-meteo.com/v1/archive"
USGS_URL = "https://api.waterdata.usgs.gov/ogcapi/v0/collections"
ZIP_URL = "https://api.zippopotam.us/us/"
NEWS_FEEDS = {
    "WMUR": "https://www.wmur.com/topstories-rss",
    "WBZ": "https://www.cbsnews.com/boston/latest/rss/local-news",
}

PAST_DAYS = 7
HPA_TO_INHG = 0.0295299830714
DISCHARGE, GAGE_HEIGHT = "00060", "00065"
MEDIA = "{http://search.yahoo.com/mrss/}"


class ProviderError(Exception):
    pass


def _fetch(url, params=None):
    if params:
        url += "?" + urllib.parse.urlencode(params, safe=",:/")
    host = urllib.parse.urlsplit(url).netloc
    request = urllib.request.Request(url, headers={"User-Agent": USER_AGENT})
    try:
        with urllib.request.urlopen(request, timeout=TIMEOUT_SECONDS) as response:
            return response.read()
    except urllib.error.HTTPError as e:
        raise ProviderError(f"{host} returned HTTP {e.code}") from e
    except OSError as e:
        raise ProviderError(f"{host} could not be reached: {e}") from e


def _fetch_json(url, params=None):
    try:
        return json.loads(_fetch(url, params))
    except ValueError as e:
        raise ProviderError(f"{urllib.parse.urlsplit(url).netloc} sent an unreadable reply") from e


# ---------------------------------------------------------------- weather

_CODES = {  # WMO code: (text, day icon, night icon)
    0: ("Clear", 32, 31), 1: ("Mainly clear", 34, 33), 2: ("Partly cloudy", 30, 29),
    3: ("Overcast", 26, 26), 45: ("Fog", 20, 20), 48: ("Fog", 20, 20),
    51: ("Drizzle", 9, 9), 53: ("Drizzle", 9, 9), 55: ("Drizzle", 9, 9),
    56: ("Freezing drizzle", 8, 8), 57: ("Freezing drizzle", 8, 8),
    61: ("Rain", 11, 11), 63: ("Rain", 12, 12), 65: ("Rain", 40, 40),
    66: ("Freezing rain", 10, 10), 67: ("Freezing rain", 10, 10),
    71: ("Snow", 14, 14), 73: ("Snow", 16, 16), 75: ("Snow", 42, 42), 77: ("Snow grains", 13, 13),
    80: ("Rain showers", 11, 11), 81: ("Rain showers", 11, 11), 82: ("Rain showers", 40, 40),
    85: ("Snow showers", 14, 14), 86: ("Snow showers", 42, 42),
    95: ("Thunderstorm", 4, 4), 96: ("Thunderstorm with hail", 4, 4), 99: ("Thunderstorm with hail", 4, 4),
}


def describe_code(code, is_day=True):
    text, day, night = _CODES.get(code, ("Unknown", 44, 44))
    return text, f"wx_sun_{day if is_day else night:02d}{'d' if is_day else 'n'}"


_FIELDS = {
    "temperature_2m": "temp", "apparent_temperature": "feels", "relative_humidity_2m": "humidity",
    "wind_speed_10m": "wind", "wind_direction_10m": "windDir", "precipitation": "precip",
    "surface_pressure": "pressure",
}


def _entry(raw):
    entry = {name: raw.get(field) for field, name in _FIELDS.items()}
    if entry["pressure"] is not None:
        entry["pressure"] *= HPA_TO_INHG
    entry["time"] = raw["time"]
    entry["text"], entry["icon"] = describe_code(raw.get("weather_code"), raw.get("is_day", 1) != 0)
    return entry


def _rows(block):
    keys = list(block)
    return [dict(zip(keys, values)) for values in zip(*block.values())]


def get_weather(lat, lon, days):
    """Current conditions plus hourly and daily rows, from PAST_DAYS ago to `days` ahead."""
    fields = ",".join(_FIELDS) + ",weather_code,is_day"
    data = _fetch_json(FORECAST_URL, {
        "latitude": lat, "longitude": lon, "timezone": "auto", "timeformat": "unixtime",
        "temperature_unit": "fahrenheit", "wind_speed_unit": "mph", "precipitation_unit": "inch",
        "past_days": PAST_DAYS, "forecast_days": days,
        "current": fields,
        "hourly": fields + ",precipitation_probability",
        "daily": "temperature_2m_max,temperature_2m_min,precipitation_probability_max,"
                 "precipitation_sum,weather_code,wind_speed_10m_max",
    })
    try:
        hourly = [dict(_entry(r), precipChance=r.get("precipitation_probability")) for r in _rows(data["hourly"])]
        daily = []
        for r in _rows(data["daily"]):
            text, icon = describe_code(r["weather_code"])
            daily.append({
                "time": r["time"], "high": r["temperature_2m_max"], "low": r["temperature_2m_min"],
                "windMax": r["wind_speed_10m_max"], "precipChance": r["precipitation_probability_max"],
                "precip": r["precipitation_sum"], "text": text, "icon": icon,
            })
        return {"timezone": data["timezone"], "current": _entry(data["current"]), "hourly": hourly, "daily": daily}
    except (KeyError, TypeError) as e:
        raise ProviderError(f"Open-Meteo reply was missing {e}") from e


def get_last_year_average(lat, lon, today=None):
    """Average high/low for the 7 days centred on this date one year ago."""
    today = today or datetime.now().date()
    try:
        anchor = today.replace(year=today.year - 1)
    except ValueError:  # Feb 29
        anchor = today.replace(year=today.year - 1, day=28)
    daily = _fetch_json(ARCHIVE_URL, {
        "latitude": lat, "longitude": lon, "timezone": "auto", "temperature_unit": "fahrenheit",
        "start_date": anchor - timedelta(days=3), "end_date": anchor + timedelta(days=3),
        "daily": "temperature_2m_max,temperature_2m_min",
    }).get("daily", {})
    highs = [v for v in daily.get("temperature_2m_max", []) if v is not None]
    lows = [v for v in daily.get("temperature_2m_min", []) if v is not None]
    if not highs or not lows:
        return None
    return {"high": sum(highs) / len(highs), "low": sum(lows) / len(lows)}


def geocode_zip(zip_code):
    try:
        place = _fetch_json(ZIP_URL + zip_code)["places"][0]
    except (ProviderError, KeyError, IndexError) as e:
        if isinstance(e, ProviderError) and "HTTP 404" not in str(e):
            raise
        raise ProviderError(f"Zip code {zip_code} was not found") from e
    return {"lat": float(place["latitude"]), "lon": float(place["longitude"]),
            "label": f"{place['place name']}, {place['state abbreviation']}"}


# ---------------------------------------------------------------- rivers

def _features(collection, params):
    data = _fetch_json(f"{USGS_URL}/{collection}/items", {"f": "json", **params})
    return data.get("features") or []


def _miles(lat1, lon1, lat2, lon2):
    p1, p2 = math.radians(lat1), math.radians(lat2)
    a = (math.sin((p2 - p1) / 2) ** 2
         + math.cos(p1) * math.cos(p2) * math.sin(math.radians(lon2 - lon1) / 2) ** 2)
    return 3958.8 * 2 * math.asin(math.sqrt(a))


def find_gauges(lat, lon, limit=10):
    """Nearest stream gauges that are reporting live level or flow; widens until enough are found."""
    delta, found = 0.15, []
    while True:
        found = _gauges_within(lat, lon, delta)[:limit]
        if len(found) >= limit or delta >= 2.0:
            return found
        delta *= 2


def _gauges_within(lat, lon, delta):
    sites = []
    for f in _features("monitoring-locations", {
        "bbox": f"{lon - delta:.4f},{lat - delta:.4f},{lon + delta:.4f},{lat + delta:.4f}",
        "site_type_code": "ST", "agency_code": "USGS", "limit": 1000,
    }):
        p, geometry = f.get("properties") or {}, f.get("geometry") or {}
        site_id, xy = p.get("id") or f.get("id"), geometry.get("coordinates")
        if site_id and xy:
            sites.append({"id": site_id, "name": p.get("monitoring_location_name") or "Unnamed gauge",
                          "miles": _miles(lat, lon, xy[1], xy[0])})
    # Most stream sites are historical, and "latest" can be years old, so require a recent reading.
    nearest = sorted(sites, key=lambda s: s["miles"])[:200]
    if not nearest:
        return []
    cutoff = datetime.now(timezone.utc) - timedelta(days=2)
    live = set()
    for f in _features("latest-continuous", {
        "monitoring_location_id": ",".join(s["id"] for s in nearest),
        "parameter_code": f"{DISCHARGE},{GAGE_HEIGHT}", "limit": 1000,
    }):
        p = f.get("properties") or {}
        try:
            if p["value"] is not None and datetime.fromisoformat(p["time"]) >= cutoff:
                live.add(p["monitoring_location_id"])
        except (KeyError, TypeError, ValueError):
            continue
    return [s for s in nearest if s["id"] in live]


def get_river_history(site_id, days=7):
    now = datetime.now(timezone.utc)
    stamp = "%Y-%m-%dT%H:%M:%SZ"
    series = {GAGE_HEIGHT: {}, DISCHARGE: {}}
    for f in _features("continuous", {
        "monitoring_location_id": site_id, "parameter_code": f"{DISCHARGE},{GAGE_HEIGHT}",
        "datetime": f"{(now - timedelta(days=days)).strftime(stamp)}/{now.strftime(stamp)}", "limit": 10000,
    }):
        p = f.get("properties") or {}
        try:
            when = int(datetime.fromisoformat(p["time"]).timestamp())
            series[p["parameter_code"]][when] = float(p["value"])
        except (KeyError, TypeError, ValueError):
            continue
    return {"id": site_id, "level": sorted(series[GAGE_HEIGHT].items()), "flow": sorted(series[DISCHARGE].items())}


# ---------------------------------------------------------------- news

def _plain(text):
    return html.unescape(re.sub(r"<[^>]+>", " ", html.unescape(text or ""))).strip()


def _web_url(url):
    url = (url or "").strip()
    return url if url.startswith(("https://", "http://")) else None


def parse_rss(xml_bytes):
    try:
        root = ET.fromstring(xml_bytes)
    except ET.ParseError as e:
        raise ProviderError(f"News feed could not be read: {e}") from e
    items = []
    for item in root.iter("item"):
        title, link = _plain(item.findtext("title")), _web_url(item.findtext("link"))
        if not title or not link:
            continue
        image = next((_web_url(e.get("url")) for e in item.iter()
                      if e.tag in (MEDIA + "content", MEDIA + "thumbnail")
                      or (e.tag == "enclosure" and (e.get("type") or "image").startswith("image"))), None)
        try:
            published = int(parsedate_to_datetime(item.findtext("pubDate")).timestamp())
        except (TypeError, ValueError):
            published = None
        items.append({"title": title, "link": link, "description": _plain(item.findtext("description")),
                      "published": published, "image": image})
    return items


def get_news():
    """Each feed is independent, so one failing doesn't blank the other."""
    def load(url):
        try:
            return {"items": parse_rss(_fetch(url)), "error": None}
        except ProviderError as e:
            return {"items": [], "error": str(e)}
    with ThreadPoolExecutor(len(NEWS_FEEDS)) as pool:
        return dict(zip(NEWS_FEEDS, pool.map(load, NEWS_FEEDS.values())))
