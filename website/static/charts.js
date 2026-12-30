// Small SVG line chart with a crosshair tooltip. All text is set via textContent.
const NS = 'http://www.w3.org/2000/svg';
const PAD = { left: 48, right: 14, top: 10, bottom: 20 };

export function el(tag, props = {}, ...children) {
  const node = Object.assign(document.createElement(tag), props);
  node.append(...children.filter(c => c != null));
  return node;
}

function svg(tag, attrs, text) {
  const node = document.createElementNS(NS, tag);
  for (const [k, v] of Object.entries(attrs)) node.setAttribute(k, v);
  if (text != null) node.textContent = text;
  return node;
}

function niceTicks(min, max) {
  const rough = (max - min) / 3, power = 10 ** Math.floor(Math.log10(rough));
  const step = [1, 2, 2.5, 5, 10].map(m => m * power).find(s => s >= rough);
  const first = Math.floor(min / step), last = Math.ceil(max / step);
  return Array.from({ length: last - first + 1 }, (_, i) => (first + i) * step);
}

/**
 * series: [{name, color, points: [[unixSeconds, value|null], ...]}]
 * time: {hour(t), day(t), hourLabel(t), full(t)} formatters in the location's time zone
 * domain: fixed [min, max]; emptyText(allZero): message, or null to draw anyway
 */
export function lineChart({ title, series, format, axisFormat = format, time, domain, minSpan = 1, zeroText, showNow, latest }) {
  const values = series.flatMap(s => s.points.map(p => p[1])).filter(v => v != null);
  const figure = el('figure', { className: 'chart' });
  const caption = el('figcaption', {}, el('h3', { textContent: title }));
  figure.append(caption);

  const enough = series.some(s => s.points.filter(p => p[1] != null).length >= 2);
  if (!enough || (zeroText && values.every(v => v === 0))) {
    figure.classList.add('empty');
    figure.append(el('div', { className: 'message', textContent: enough ? zeroText : 'No data' }));
    return figure;
  }
  if (series.length > 1) for (const s of series) {
    const key = el('span', { className: 'key', textContent: s.name });
    key.style.setProperty('--c', s.color);
    caption.append(key);
  }
  caption.append(el('span', { className: 'latest', textContent: latest ?? `Max ${format(Math.max(...values))}` }));

  const plot = el('div', { className: 'plot' });
  const tip = el('div', { className: 'tip', hidden: true });
  const root = svg('svg', { tabindex: 0, role: 'img', 'aria-label': `${title} line chart. Use left and right arrow keys to read values.` });
  plot.append(root, tip);
  figure.append(plot);

  const lookup = new Map();
  series.forEach((s, i) => s.points.forEach(([t, v]) => {
    if (v == null) return;
    if (!lookup.has(t)) lookup.set(t, []);
    lookup.get(t)[i] = v;
  }));
  const times = [...lookup.keys()].sort((a, b) => a - b);
  const t0 = times[0], t1 = times.at(-1);
  let lo = Math.min(...values), hi = Math.max(...values);
  if (hi - lo < minSpan) { const mid = (hi + lo) / 2; lo = mid - minSpan / 2; hi = mid + minSpan / 2; }
  const ticks = niceTicks(...(domain ?? [lo, hi]));
  const yMin = ticks[0], yMax = ticks.at(-1);
  let x, y, width, height, cross, current = -1;

  function draw() {
    ({ width, height } = plot.getBoundingClientRect());
    if (width < 80 || height < 60) return;
    x = t => PAD.left + (t - t0) / (t1 - t0) * (width - PAD.left - PAD.right);
    y = v => height - PAD.bottom - (v - yMin) / (yMax - yMin) * (height - PAD.top - PAD.bottom);
    root.replaceChildren();
    const grid = (x1, y1, x2, y2, stroke = 'var(--divider)') =>
      root.append(svg('line', { x1, y1, x2, y2, stroke, 'stroke-width': 1 }));

    for (const v of ticks) {
      grid(PAD.left, y(v), width - PAD.right, y(v));
      root.append(svg('text', { x: PAD.left - 6, y: y(v) + 4, 'text-anchor': 'end' }, axisFormat(v)));
    }
    // Midnight lines; day names at noon on long spans, clock hours on short ones.
    const long = t1 - t0 > 40 * 3600;
    let lastLabel = -Infinity;
    for (let t = Math.ceil(t0 / 3600) * 3600; t <= t1; t += 3600) {
      const hour = time.hour(t);
      if (hour === 0) grid(x(t), PAD.top, x(t), height - PAD.bottom, '#3A4B60');
      const wanted = long ? hour === 12 : hour % 3 === 0;
      if (wanted && x(t) - lastLabel > 48 && x(t) > PAD.left + 12 && x(t) < width - 24) {
        root.append(svg('text', { x: x(t), y: height - 4, 'text-anchor': 'middle' }, long ? time.day(t) : time.hourLabel(t)));
        lastLabel = x(t);
      }
    }
    const now = Date.now() / 1000;
    if (showNow && now > t0 && now < t1) grid(x(now), PAD.top, x(now), height - PAD.bottom, 'var(--green)');

    for (const s of series) {
      let d = '', pen = 'M';
      for (const [t, v] of s.points) {
        if (v == null) { pen = 'M'; continue; }
        d += `${pen}${x(t).toFixed(1)},${y(v).toFixed(1)}`;
        pen = 'L';
      }
      root.append(svg('path', { d, fill: 'none', stroke: s.color, 'stroke-width': 2, 'stroke-linejoin': 'round', 'stroke-linecap': 'round' }));
    }
    cross = svg('g', {});
    root.append(cross);
  }

  function select(index) {
    if (!cross) return;
    current = Math.max(0, Math.min(times.length - 1, index));
    const t = times[current];
    cross.replaceChildren(svg('line', { x1: x(t), x2: x(t), y1: PAD.top, y2: height - PAD.bottom, stroke: 'var(--muted)' }));
    tip.replaceChildren(el('span', { textContent: time.full(t) }));
    lookup.get(t).forEach((v, i) => {
      cross.append(svg('circle', { cx: x(t), cy: y(v), r: 5, fill: series[i].color, stroke: 'var(--panel2)', 'stroke-width': 2 }));
      const key = el('span', { className: 'key', textContent: series[i].name });
      key.style.setProperty('--c', series[i].color);
      tip.append(el('div', {}, el('b', { textContent: format(v) }), key));
    });
    tip.hidden = false;
    const left = x(t) + 12;
    tip.style.left = `${left + tip.offsetWidth > width ? Math.max(0, x(t) - 12 - tip.offsetWidth) : left}px`;
  }
  function clear() { tip.hidden = true; cross?.replaceChildren(); }

  root.addEventListener('pointermove', e => {
    if (!x) return;
    const px = e.clientX - root.getBoundingClientRect().left;
    let best = 0;
    times.forEach((t, i) => { if (Math.abs(x(t) - px) < Math.abs(x(times[best]) - px)) best = i; });
    select(best);
  });
  root.addEventListener('pointerleave', clear);
  root.addEventListener('focus', () => { if (root.matches(':focus-visible')) select(current < 0 ? 0 : current); });
  root.addEventListener('blur', clear);
  root.addEventListener('keydown', e => {
    const step = { ArrowLeft: -1, ArrowRight: 1 }[e.key];
    if (step) { e.preventDefault(); select(current + step); }
  });
  new ResizeObserver(() => { clear(); draw(); }).observe(plot);
  return figure;
}
