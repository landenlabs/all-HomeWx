// NEXRAD radar over OpenStreetMap, with a loop of the last 2 hours in 5-minute steps.
const IEM = 'https://mesonet.agron.iastate.edu/cache/tile.py/1.0.0/';
const STEP = 5 * 60_000, FRAMES = 25, FRAME_MS = 400;

export function initRadar(place) {
  const button = document.getElementById('radarPlay'), text = document.getElementById('radarText');
  const clock = ms => new Date(ms).toLocaleTimeString([], { hour: 'numeric', minute: '2-digit' });
  let map, live, home, frames = [], timer, visible = false, run = 0;

  const layer = (path, opacity) => L.tileLayer(`${IEM}${path}/{z}/{x}/{y}.png`, {
    opacity, maxZoom: 14, attribution: 'Radar: Iowa Environmental Mesonet / NWS',
  });

  function create() {
    map = L.map('map', { fadeAnimation: false }).setView([place.lat, place.lon], 7);
    L.tileLayer('https://tile.openstreetmap.org/{z}/{x}/{y}.png', {
      maxZoom: 14, attribution: '© <a href="https://www.openstreetmap.org/copyright">OpenStreetMap</a> contributors',
    }).addTo(map);
    home = L.circleMarker([place.lat, place.lon], { radius: 6, color: '#fff', weight: 2, fillColor: '#8B0000', fillOpacity: 1 }).addTo(map);
    showLive();
  }

  function showLive() {
    live?.remove();
    live = layer('nexrad-n0q-900913', 0.7);
    let failed = false;
    live.on('tileerror', () => { failed = true; });
    live.on('load', () => { if (!timer && !frames.length) text.textContent = failed ? 'Some radar tiles could not be loaded' : `Updated ${clock(Date.now())}`; });
    live.addTo(map);
  }

  function stop() {
    run++;
    clearInterval(timer);
    timer = null;
    frames.forEach(f => f.layer.remove());
    frames = [];
    button.textContent = '▶ Play';
  }

  async function play() {
    const thisRun = ++run;
    button.textContent = '■ Stop';
    // The newest composite takes a few minutes to publish, so end one step back.
    const newest = Math.floor(Date.now() / STEP) * STEP - STEP;
    let loaded = 0;
    text.textContent = 'Loading radar… 0%';
    frames = Array.from({ length: FRAMES }, (_, i) => {
      const at = newest - (FRAMES - 1 - i) * STEP;
      const stamp = new Date(at).toISOString().slice(0, 16).replace(/\D/g, '');
      return { at, failed: false, layer: layer(`ridge::USCOMP-N0Q-${stamp}`, 0) };
    });
    // All frames stay on the map, hidden, so playback only flips opacity.
    await Promise.all(frames.map(f => new Promise(done => {
      f.layer.on('tileerror', () => { f.failed = true; });
      f.layer.once('load', () => {
        if (thisRun === run) text.textContent = `Loading radar… ${Math.round(++loaded * 100 / FRAMES)}%`;
        done();
      });
      f.layer.once('remove', done);
      f.layer.addTo(map);
    })));
    if (thisRun !== run) return;
    const good = frames.filter(f => !f.failed);
    if (!good.length) {
      stop();
      showLive();
      text.textContent = 'Radar history could not be loaded';
      return;
    }
    live.remove();
    let index = 0, shown;
    const next = () => {
      shown?.layer.setOpacity(0);
      shown = good[index];
      shown.layer.setOpacity(0.7);
      text.textContent = clock(shown.at);
      index = (index + 1) % good.length;
    };
    next();
    timer = setInterval(next, FRAME_MS);
  }

  button.onclick = () => { if (frames.length) { stop(); showLive(); } else play(); };

  return {
    show() {
      visible = true;
      if (!map) create(); else { map.invalidateSize(); if (!frames.length) showLive(); }
    },
    hide() { visible = false; if (map && frames.length) { stop(); showLive(); } },
    refresh() { if (visible && !frames.length) showLive(); },
    moveTo(next) {
      place = next;
      if (!map) return;
      if (frames.length) { stop(); showLive(); }
      map.setView([next.lat, next.lon], 7);
      home.setLatLng([next.lat, next.lon]);
    },
  };
}
