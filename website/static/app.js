import { el, lineChart } from './charts.js';
import { initRadar } from './radar.js';

const $ = id => document.getElementById(id);
const MINUTE = 60_000, HOUR = 3600;
const WARM = '#FDB813', COOL = '#8AB4F8', PURPLE = '#B388FF';
const DEFAULTS = {
  place: { lat: 42.7883, lon: -71.2003, label: 'Salem, NH' },
  days: 7, darken: 45, gauges: null, range: 'hourly', graph: false,
};

// ---------------------------------------------------------------- settings and API

let settings = { ...DEFAULTS };
try { settings = { ...DEFAULTS, ...JSON.parse(localStorage.getItem('homewx')) }; } catch { /* use defaults */ }
const save = changes => {
  Object.assign(settings, changes);
  try { localStorage.setItem('homewx', JSON.stringify(settings)); } catch { /* private browsing */ }
};

async function api(name, params = {}) {
  let response;
  try {
    response = await fetch(`api/${name}?${new URLSearchParams(params)}`);
  } catch {
    throw new Error('Cannot reach the web server');
  }
  const body = await response.json();
  if (!response.ok) throw new Error(body.error);
  return body;
}
const placeParams = () => ({ lat: settings.place.lat, lon: settings.place.lon });

// ---------------------------------------------------------------- formatting

const time = {};
function setTimeZone(timeZone) {
  const make = options => {
    const f = new Intl.DateTimeFormat('en-US', { timeZone, ...options });
    return t => f.format(new Date(t * 1000));
  };
  const hour = make({ hour: 'numeric', hourCycle: 'h23' });
  Object.assign(time, {
    hour: t => Number(hour(t)),
    day: make({ weekday: 'short' }),
    hourLabel: make({ hour: 'numeric' }),
    full: make({ weekday: 'short', month: 'short', day: 'numeric', hour: 'numeric', minute: '2-digit' }),
    date: make({ weekday: 'short', month: 'short', day: 'numeric' }),
    weekday: make({ weekday: 'long' }),
    monthDay: make({ month: 'short', day: 'numeric' }),
    key: make({ year: 'numeric', month: '2-digit', day: '2-digit' }),
  });
}
setTimeZone(undefined);

const fmt = (v, unit = '', digits = 0) => v == null ? '--' : (Number(v.toFixed(digits)) || 0).toFixed(digits) + unit;
const signed = (v, unit) => v == null ? '' : (v >= 0 ? '+' : '') + fmt(v, unit);
const DIRECTIONS = ['N', 'NE', 'E', 'SE', 'S', 'SW', 'W', 'NW'];
const direction = d => d == null ? '--' : `${DIRECTIONS[Math.round(d / 45) % 8]} (${Math.round(d)}°)`;
const iconUrl = name => `img/${name}.png`;
const nowSeconds = () => Date.now() / 1000;
const mean = list => list.length ? list.reduce((a, b) => a + b, 0) / list.length : null;

// ---------------------------------------------------------------- weather panel

let weather = null, lastYear = null, weatherError = '';
let viewed = null;      // null = now, otherwise {day} or {hour}
let revertTimer;

const todayIndex = () => weather.daily.findIndex(d => time.key(d.time) === time.key(nowSeconds()));
const hoursOf = day => weather.hourly.filter(h => time.key(h.time) === time.key(day.time));

function extreme(rows, field, pickHigh) {
  let best = null;
  for (const r of rows) {
    if (r[field] != null && (!best || (pickHigh ? r[field] > best[field] : r[field] < best[field]))) best = r;
  }
  return best;
}
const extremeText = (row, field, unit) => row ? `${fmt(row[field], unit)} (${time.hourLabel(row.time)})` : '--';

function delta(field, hoursAhead) {
  const target = weather.current.time + hoursAhead * HOUR;
  const row = weather.hourly.reduce((a, b) => Math.abs(b.time - target) < Math.abs(a.time - target) ? b : a);
  return row[field] == null || weather.current[field] == null ? null : row[field] - weather.current[field];
}

function background(icon, wind) {
  const code = Number(icon.slice(7, 9));
  if ([4, 8, 9, 10, 11, 12, 13, 14, 16, 40, 42].includes(code)) return 'rainy';
  if (wind >= 20) return 'windy';
  return [31, 32, 33, 34].includes(code) ? 'clear' : 'cloudy';
}

function renderWeather() {
  $('place').textContent = settings.place.label;
  $('weather').style.setProperty('--darken', settings.darken / 100);
  $('weatherStatus').textContent = weatherError;
  const bar = $('titleBar'), now = nowSeconds();
  bar.className = '';
  if (!weather) {
    $('dateText').textContent = time.full(now);
    $('olderDay').disabled = $('newerDay').disabled = true;
    if (weatherError) $('temp').textContent = 'Weather unavailable';
    return;
  }

  let main, big, trends, day;
  if (viewed?.hour) {
    main = viewed.hour;
    big = main.temp;
    trends = 'Hourly value';
    day = weather.daily.find(d => time.key(d.time) === time.key(main.time));
    $('dateText').textContent = time.full(main.time);
    bar.className = main.time < now ? 'past' : 'future';
  } else if (viewed?.day) {
    day = viewed.day;
    const rows = hoursOf(day);
    const average = f => mean(rows.map(r => r[f]).filter(v => v != null));
    const isPast = weather.daily.indexOf(day) < todayIndex();
    main = { ...day, feels: null, humidity: average('humidity'), wind: average('wind'), windDir: null, pressure: average('pressure') };
    big = day.high;
    trends = `Low ${fmt(day.low, '°F')}`;
    $('dateText').textContent = `${time.date(day.time + 12 * HOUR)} (${isPast ? 'past' : 'forecast'})`;
    bar.className = isPast ? 'past' : 'future';
  } else {
    main = weather.current;
    big = main.temp;
    trends = [signed(delta('temp', 1), '°F/1hr'), signed(delta('temp', 4), '°F/4hr')].join('\n');
    day = weather.daily[todayIndex()];
    $('dateText').textContent = time.full(now);
  }

  const live = !viewed;
  const rows = day ? hoursOf(day) : [];
  if (live) rows.push(weather.current);
  const averaged = viewed?.day ? ' avg' : '';
  const pressureTrend = live ? delta('pressure', 6) : null;
  const details = [
    ['Condition', main.text],
    viewed?.day ? ['Precip chance', fmt(main.precipChance, '%')] : ['Feels like', fmt(main.feels, '°F')],
    ['Temp max', extremeText(extreme(rows, 'temp', true), 'temp', '°F')],
    ['Temp min', extremeText(extreme(rows, 'temp', false), 'temp', '°F')],
    ['Wind' + averaged, fmt(main.wind, ' mph')],
    viewed?.day ? null : ['Direction', direction(main.windDir)],
    ['Wind max', extremeText(extreme(rows, 'wind', true), 'wind', ' mph')],
    ['Wind min', extremeText(extreme(rows, 'wind', false), 'wind', ' mph')],
    ['Humidity' + averaged, fmt(main.humidity, '%')],
    ['Precip', fmt(main.precip, ' in', 2)],
    ['Pressure' + averaged, fmt(main.pressure, ' inHg', 2) + (pressureTrend == null ? '' : ` (${pressureTrend >= 0 ? '+' : ''}${fmt(pressureTrend, '', 2)}/6hr)`)],
    live ? ['Last year max / min', lastYear ? `${fmt(lastYear.high, '°F')} / ${fmt(lastYear.low, '°F')}` : '--'] : null,
  ];
  $('temp').textContent = fmt(big, '°F');
  $('trends').textContent = trends;
  $('icon').src = iconUrl(main.icon);
  $('icon').alt = main.text;
  $('icon').hidden = false;
  $('weather').style.setProperty('--photo', `url("img/wx_bg_${background(main.icon, main.wind)}.jpg")`);
  $('details').replaceChildren(...details.filter(Boolean).map(([k, v]) =>
    el('div', {}, el('dt', { textContent: k }), el('dd', { textContent: v }))));

  const index = weather.daily.indexOf(day);
  $('olderDay').disabled = index <= 0;
  $('newerDay').disabled = index >= weather.daily.length - 1;
}

function view(next) {
  clearTimeout(revertTimer);
  viewed = next;
  if (next) revertTimer = setTimeout(() => view(null), 2 * MINUTE);
  renderWeather();
}
function stepDay(step) {
  const today = todayIndex();
  const shown = viewed?.day ?? weather.daily.find(d => viewed?.hour && time.key(d.time) === time.key(viewed.hour.time));
  const index = (shown ? weather.daily.indexOf(shown) : today) + step;
  view(index === today ? null : { day: weather.daily[index] });
}
$('olderDay').onclick = () => stepDay(-1);
$('newerDay').onclick = () => stepDay(1);
$('dateText').onclick = () => view(null);

let weatherRequest = 0;
async function loadWeather() {
  const request = ++weatherRequest;
  const place = placeParams();
  try {
    const result = await api('weather', { ...place, days: settings.days });
    if (request !== weatherRequest) return;   // location changed meanwhile
    weather = result.data;
    setTimeZone(weather.timezone);
    weatherError = result.error ? `Showing data from ${time.full(result.updated)}: ${result.error}` : '';
    viewed = null;
  } catch (e) {
    if (request !== weatherRequest) return;
    weatherError = e.message;
  }
  renderWeather();
  renderForecast();
  try {
    const result = await api('lastyear', place);
    if (request === weatherRequest) lastYear = result.data;
  } catch { /* optional extra: shown as "--" and retried on the next refresh */ }
  if (request === weatherRequest) renderWeather();
}

// ---------------------------------------------------------------- forecast panel

const forecastDays = () => weather.daily.slice(Math.max(0, todayIndex()));
const forecastHours = () => weather.hourly.filter(h => h.time >= weather.daily[Math.max(0, todayIndex())].time);
const pastHours = () => weather.hourly.filter(h => h.time <= nowSeconds());

function renderForecast() {
  const { range, graph } = settings;
  for (const b of $('ranges').children) {
    b.classList.toggle('selected', b.dataset.range === range);
    b.setAttribute('aria-pressed', b.dataset.range === range);
  }
  $('viewToggle').textContent = graph ? 'Show cards' : 'Show graphs';
  $('periods').hidden = !(graph && range === 'hourly');
  const body = $('forecastBody');
  if (!weather) {
    body.replaceChildren(el('p', { className: 'message', textContent: weatherError || 'Loading…' }));
    return;
  }
  body.replaceChildren(graph ? forecastCharts(range) : forecastCards(range));
  body.scrollTop = 0;
  if (!graph && range === 'hourly') {
    const card = body.querySelector('.now');
    if (card) body.scrollTop = card.offsetTop - body.offsetTop - 8;
  }
}

function forecastCards(range) {
  const cards = el('div', { className: 'cards' });
  const daily = range === 'daily';
  const rows = daily ? forecastDays() : range === 'past' ? pastHours().reverse() : forecastHours();
  const rounded = (list, f) => list.map(r => r[f]).filter(v => v != null).map(Math.round);
  const max = Math.max(...rounded(rows, daily ? 'high' : 'temp'));
  const min = Math.min(...rounded(rows, daily ? 'low' : 'temp'));
  const wettest = Math.max(...rounded(rows, 'precipChance'));
  let lastDay, parity = 1;

  for (const r of rows) {
    const key = time.key(r.time);
    if (!daily && key !== lastDay) {
      lastDay = key;
      parity ^= 1;
      cards.append(el('div', { className: `card dayHeader ${parity ? 'alt' : ''}` },
        el('div', { textContent: time.weekday(r.time) }), el('div', { textContent: time.monthDay(r.time) })));
    }
    const high = Math.round(daily ? r.high : r.temp), low = Math.round(daily ? r.low : r.temp);
    const isMax = high === max, isMin = low === min;
    const highlight = range === 'past' ? '' :
      wettest >= 50 && r.precipChance === wettest ? 'precip' : isMax ? 'max' : isMin ? 'min' : '';
    const isNow = !daily && r.time <= nowSeconds() && nowSeconds() < r.time + HOUR;
    const past = range === 'past';
    const wet = past ? r.precip > 0 : r.precipChance > 0;
    const card = el('button', { className: `card ${highlight} ${!daily && parity ? 'alt' : ''} ${isNow ? 'now' : ''}` },
      el('div', { className: 'when', textContent: daily ? time.date(r.time + 12 * HOUR) : time.hourLabel(r.time) }),
      el('img', { src: iconUrl(r.icon), alt: r.text, title: r.text }),
      el('div', {}, el('b', { className: isMax ? 'hot' : !daily && isMin ? 'cold' : '', textContent: fmt(daily ? r.high : r.temp, '°F') })),
      daily ? el('div', { className: isMin ? 'cold' : '', textContent: fmt(r.low, '°F') }) : null,
      el('div', { textContent: fmt(daily ? r.windMax : r.wind, ' mph') }),
      el('div', { className: wet ? 'wet' : '', textContent: past ? fmt(r.precip, ' in', 2) : fmt(r.precipChance, '%') }),
      past ? el('div', { textContent: fmt(r.pressure, ' inHg', 2) }) : null);
    card.onclick = () => view(daily ? { day: r } : { hour: r });
    cards.append(card);
  }
  return cards;
}

function forecastCharts(range) {
  const daily = range === 'daily', past = range === 'past';
  let rows = daily ? forecastDays().map(d => ({ ...d, time: d.time + 12 * HOUR })) : past ? pastHours() : forecastHours();
  if (range === 'hourly') {
    const period = document.querySelector('[name=period]:checked').value, now = nowSeconds();
    if (period === 'today') rows = rows.filter(r => time.key(r.time) === time.key(now));
    if (period === 'plus24') rows = rows.filter(r => r.time > now - HOUR && r.time <= now + 24 * HOUR);
  }
  const points = f => rows.map(r => [r.time, r[f]]);
  const clock = daily ? { ...time, full: time.date } : time;
  const chart = options => lineChart({ time: clock, showNow: !past, ...options });
  const one = (name, f) => [{ name, color: WARM, points: points(f) }];
  return el('div', { className: 'charts' },
    chart({
      title: 'Temperature (°F)', format: v => fmt(v, '°F'), axisFormat: v => fmt(v, '°'), minSpan: 6,
      series: daily ? [{ name: 'High', color: WARM, points: points('high') }, { name: 'Low', color: COOL, points: points('low') }] : one('Temperature', 'temp'),
    }),
    chart({
      title: daily ? 'Max wind speed (mph)' : 'Wind speed (mph)', format: v => fmt(v, ' mph'), axisFormat: v => fmt(v), minSpan: 6,
      series: one('Wind', daily ? 'windMax' : 'wind'), zeroText: past ? 'No wind recorded' : 'No wind expected',
    }),
    past
      ? chart({ title: 'Precipitation (in)', format: v => fmt(v, ' in', 2), axisFormat: v => fmt(v, '', 2), minSpan: 0.05, series: one('Precipitation', 'precip'), zeroText: 'No precipitation recorded' })
      : chart({ title: 'Precipitation chance (%)', format: v => fmt(v, '%'), domain: [0, 100], series: one('Chance', 'precipChance'), zeroText: 'No precipitation expected' }),
    past ? chart({ title: 'Pressure (inHg)', format: v => fmt(v, ' inHg', 2), axisFormat: v => fmt(v, '', 2), minSpan: 0.2, series: one('Pressure', 'pressure') }) : null);
}

$('ranges').onclick = e => { if (e.target.dataset.range) { save({ range: e.target.dataset.range }); renderForecast(); } };
$('viewToggle').onclick = () => { save({ graph: !settings.graph }); renderForecast(); };
$('periods').onchange = renderForecast;

// ---------------------------------------------------------------- rivers

const findGauges = async place => (await api('gauges', { lat: place.lat, lon: place.lon })).data;
let riverRequest = 0;

async function loadRivers() {
  const request = ++riverRequest, panel = $('rivers');
  if (!panel.children.length) panel.append(el('p', { className: 'message', textContent: 'Loading river gauges…' }));
  try {
    const gauges = settings.gauges ?? (await findGauges(settings.place)).slice(0, 3);
    const cards = await Promise.all(gauges.map(async gauge => {
      try { return riverCard(gauge, await api('river', { site: gauge.id })); }
      catch (e) { return el('section', { className: 'river' }, el('h2', { textContent: gauge.name }), el('p', { className: 'status', textContent: e.message })); }
    }));
    if (request !== riverRequest) return;
    panel.replaceChildren(...(cards.length ? cards : [el('p', { className: 'message', textContent: 'No river gauges selected. Choose some in Settings.' })]));
  } catch (e) {
    if (request === riverRequest) panel.replaceChildren(el('p', { className: 'message', textContent: e.message }));
  }
}

// Level and flow get separate charts: their scales are unrelated.
function riverCard(gauge, { data, error }) {
  const chart = (title, points, color, format, minSpan) => points.length ? lineChart({
    title, time, format, axisFormat: v => format(v).split(' ')[0], minSpan,
    series: [{ name: title, color, points }], latest: `Now ${format(points.at(-1)[1])}`,
  }) : null;
  const flowDigits = Math.max(...data.flow.map(p => p[1])) < 10 ? 1 : 0;
  const level = v => fmt(v, ' ft', 2), flow = v => fmt(v, ' cfs', flowDigits);
  const table = el('details', {}, el('summary', { textContent: 'Data table' }));
  table.ontoggle = () => {
    if (table.children.length > 1) return;
    const flows = new Map(data.flow), levels = new Map(data.level);
    const times = [...new Set([...flows.keys(), ...levels.keys()])].sort((a, b) => b - a);
    const row = (tag, cells) => el('tr', {}, ...cells.map(c => el(tag, { textContent: c })));
    table.append(el('div', {}, el('table', {}, row('th', ['Time', 'Level', 'Flow']),
      ...times.map(t => row('td', [time.full(t), level(levels.get(t)), flow(flows.get(t))])))));
  };
  return el('section', { className: 'river' },
    el('h2', { textContent: `${gauge.name} (${fmt(gauge.miles, ' mi', 1)})` }),
    error ? el('p', { className: 'status', textContent: error }) : null,
    chart('Level (ft)', data.level, COOL, level, 0.2),
    chart('Flow (cfs)', data.flow, PURPLE, flow, 1),
    data.level.length || data.flow.length ? table : el('p', { className: 'message', textContent: 'No readings in the last 7 days' }));
}

// ---------------------------------------------------------------- news

const DROUGHT_PAGE = 'https://droughtmonitor.unl.edu/CurrentMap/StateDroughtMonitor.aspx?NH';
const DROUGHT_IMAGE = 'https://droughtmonitor.unl.edu/data/png/current/current_nh_trd.png';
let news = null, newsError = '', newsTab = 'WMUR';

async function loadNews() {
  try { news = (await api('news')).data; newsError = ''; } catch (e) { newsError = e.message; }
  if (newsTab !== 'Stocks' && newsTab !== 'Drought') renderNews();
}

function renderNews() {
  $('newsTabs').replaceChildren(...['WMUR', 'WBZ', 'Drought', 'Stocks'].map(name => el('button', {
    textContent: name, className: name === newsTab ? 'selected' : '', onclick: () => { newsTab = name; renderNews(); },
  })));
  const body = $('newsBody');
  if (newsTab === 'Stocks') return body.replaceChildren(el('iframe', { src: 'stocks.html', title: 'Stock market overview' }));
  if (newsTab === 'Drought') {
    return body.replaceChildren(el('figure', {},
      el('img', { src: DROUGHT_IMAGE, alt: 'Current New Hampshire drought map' }),
      el('figcaption', {}, el('a', { href: DROUGHT_PAGE, target: '_blank', rel: 'noopener', textContent: 'Open the US Drought Monitor page' }))));
  }
  const feed = news?.[newsTab];
  if (!feed?.items.length) {
    return body.replaceChildren(el('p', { className: 'message', textContent: feed?.error || newsError || (news ? 'No data available' : 'Loading…') }));
  }
  body.replaceChildren(...feed.items.map(item => el('a', { className: 'story', href: item.link, target: '_blank', rel: 'noopener noreferrer' },
    item.image ? el('img', { src: item.image, alt: '', loading: 'lazy' }) : null,
    el('div', {}, el('strong', { textContent: item.title }),
      el('p', { textContent: item.description }),
      item.published ? el('small', { textContent: time.full(item.published) }) : null))));
}

// ---------------------------------------------------------------- settings dialog

let draft;   // {place, gauges} being edited
async function showGauges() {
  const place = draft.place, list = $('gaugeList');
  list.textContent = 'Searching for nearby gauges…';
  try {
    const found = await findGauges(place);
    if (place !== draft.place) return;
    const chosen = draft.gauges ?? found.slice(0, 3);
    const all = [...chosen.filter(c => !found.some(f => f.id === c.id)), ...found];
    draft.boxes = all.map(gauge => ({ gauge, box: el('input', { type: 'checkbox', checked: chosen.some(c => c.id === gauge.id) }) }));
    list.replaceChildren(...(all.length ? draft.boxes.map(({ gauge, box }) =>
      el('label', {}, box, ` ${gauge.name} (${fmt(gauge.miles, ' mi', 1)})`)) : ['No gauges found nearby']));
  } catch (e) {
    if (place === draft.place) list.textContent = e.message;
  }
}

$('settingsButton').onclick = () => {
  draft = { place: settings.place, gauges: settings.gauges, boxes: null };
  $('zipInput').value = '';
  $('zipInput').placeholder = settings.place.label;
  $('daysInput').value = settings.days;
  $('darkenInput').value = settings.darken;
  $('settingsStatus').textContent = '';
  $('settings').showModal();
  showGauges();
};

async function lookUpZip() {
  const zip = $('zipInput').value.trim();
  if (!zip || zip === draft.zip) return;
  const place = (await api('geocode', { zip })).data;
  Object.assign(draft, { zip, place, gauges: null, boxes: null });
  $('settingsStatus').textContent = place.label;
  await showGauges();
}
const report = e => { $('settingsStatus').textContent = e.message; };
$('zipInput').onchange = () => lookUpZip().catch(report);

$('settingsSave').onclick = async () => {
  if (!$('daysInput').reportValidity()) return;
  try { await lookUpZip(); } catch (e) { return report(e); }
  const gauges = draft.boxes ? draft.boxes.filter(b => b.box.checked).map(b => b.gauge) : draft.gauges;
  if (gauges?.length > 6) return report(new Error('Choose at most 6 river gauges'));
  apply({ place: draft.place, gauges, days: Number($('daysInput').value), darken: Number($('darkenInput').value) });
};
$('settingsReset').onclick = () => apply(DEFAULTS);

function apply(changes) {
  const moved = changes.place.lat !== settings.place.lat || changes.place.lon !== settings.place.lon;
  save(changes);
  $('settings').close();
  if (moved) {
    weather = lastYear = viewed = null;
    $('temp').textContent = 'Loading…';
    $('trends').textContent = '';
    $('icon').hidden = true;
    $('details').replaceChildren();
    radar.moveTo(settings.place);
  }
  renderWeather();
  $('rivers').replaceChildren();
  loadWeather();
  loadRivers();
}

// ---------------------------------------------------------------- tabs, start-up and refresh

const radar = initRadar(settings.place);
function showTab() {
  const wanted = location.hash.slice(1);
  const tab = ['forecast', 'radar', 'rivers', 'news'].includes(wanted) ? wanted : 'forecast';
  document.querySelectorAll('.panel').forEach(p => p.classList.toggle('selected', p.id === tab));
  document.querySelectorAll('#tabs a').forEach(a => {
    a.classList.toggle('selected', a.hash === `#${tab}`);
    if (a.hash === `#${tab}`) a.setAttribute('aria-current', 'page'); else a.removeAttribute('aria-current');
  });
  if (tab === 'radar') radar.show(); else radar.hide();
}
addEventListener('hashchange', showTab);

renderWeather();
renderForecast();
renderNews();
showTab();
loadWeather();
loadRivers();
loadNews();
setInterval(() => { if (!viewed) renderWeather(); }, MINUTE / 2);

const jobs = [[loadWeather, 10], [loadNews, 10], [loadRivers, 15], [() => radar.refresh(), 5]]
  .map(([run, minutes]) => ({ run, every: minutes * MINUTE, last: Date.now() }));
function refreshDue() {
  if (document.hidden) return;
  for (const job of jobs) if (Date.now() - job.last >= job.every) { job.last = Date.now(); job.run(); }
}
setInterval(refreshDue, MINUTE / 2);
document.addEventListener('visibilitychange', refreshDue);
addEventListener('online', () => { jobs.forEach(j => { j.last = 0; }); refreshDue(); });
