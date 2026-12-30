# HomeWx website

A browser version of the Android dashboard using only public, keyless data sources.
It needs Python 3.11 or later and has no packages to install.

    cd website
    python server.py

Then open http://127.0.0.1:8000/. Use `--port 8080` to change the port. `--host 0.0.0.0` lets other
devices on your network connect; there is no login, so don't expose it to the internet as is.

Run the offline tests with `python -m unittest`.

| File | Purpose |
|---|---|
| `server.py` | Serves the page and `/api/*`, with an in-memory cache |
| `providers.py` | Open-Meteo, USGS, Zippopotam and RSS requests (no web-server code) |
| `static/` | The page: HTML, CSS, JavaScript, icons and a local copy of Leaflet 1.9.4 |

Settings (location, forecast days, gauges) are stored in each browser. Radar and map tiles, the
drought map, the stocks widget and news images load directly from their providers.
