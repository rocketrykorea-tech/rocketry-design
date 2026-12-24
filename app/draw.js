// SPDX-License-Identifier: GPL-3.0-or-later
// The rocket drawing and the flight plot, as in the Android app (RocketView.java, PlotView.java).
'use strict';

const css = name => getComputedStyle(document.documentElement).getPropertyValue('--' + name).trim();
const isDark = () => matchMedia('(prefers-color-scheme: dark)').matches;

/** 1, 2 or 5 times a power of ten, at least the given size. */
function niceStep(size) {
  const base = Math.pow(10, Math.floor(Math.log10(size)));
  for (const m of [1, 2, 5]) if (m * base >= size * (1 - 1e-9)) return m * base;
  return 10 * base;
}

function tickText(value, step) {
  const digits = Math.max(0, -Math.floor(Math.log10(step) + 1e-9));
  return (Math.abs(value) < step * 1e-6 ? 0 : value).toFixed(Math.min(6, digits));
}

/**
 * Touch (and, on a computer, mouse) gestures. Touch events are used because WebKit lets them keep
 * the page scrolling until a gesture is claimed. take(dx, dy): whether a one-finger drag belongs to
 * the element; otherwise it scrolls the page.
 */
function gestures(element, { tap, drag, pinch, take, down, up }) {
  let start = null, last = null, spread = 0, moved = false, claimed = false;
  const at = p => {
    const box = element.getBoundingClientRect();
    return { x: p.clientX - box.left, y: p.clientY - box.top };
  };
  const middle = touches => {
    const a = at(touches[0]), b = at(touches[1]);
    return { x: (a.x + b.x) / 2, y: (a.y + b.y) / 2, spread: Math.hypot(a.x - b.x, a.y - b.y) };
  };
  const begin = p => {
    start = last = p;
    moved = false;
    claimed = !!(down && down(p.x, p.y));
  };
  const move = (p, event) => {
    if (!start) return;
    if (!moved && Math.hypot(p.x - start.x, p.y - start.y) >= 8) {
      moved = true;
      if (!claimed) claimed = !!(take && take(p.x - start.x, p.y - start.y));
    }
    if (claimed) {
      if (event.cancelable) event.preventDefault();
      if (moved && drag) drag(p.x - last.x, p.y - last.y, p.x, p.y);
    }
    last = p;
  };
  element.addEventListener('touchstart', event => {
    if (event.touches.length === 1) {
      begin(at(event.touches[0]));
      if (claimed && event.cancelable) event.preventDefault();
    } else if (event.touches.length === 2 && pinch) {
      spread = middle(event.touches).spread;
      moved = true;
      if (event.cancelable) event.preventDefault();
    }
  }, { passive: false });
  element.addEventListener('touchmove', event => {
    if (event.touches.length === 2 && pinch) {
      if (event.cancelable) event.preventDefault();
      const m = middle(event.touches);
      if (spread > 10 && m.spread > 10) pinch(m.spread / spread, m.x, m.y);
      spread = m.spread;
    } else if (event.touches.length === 1) {
      move(at(event.touches[0]), event);
    }
  }, { passive: false });
  element.addEventListener('touchend', event => {
    if (event.touches.length === 1) { // continue from the finger that stays down, without a jump
      last = at(event.touches[0]);
      claimed = true;
      return;
    }
    if (event.touches.length) return;
    if (start && !moved && tap) tap(start.x, start.y);
    if (up) up();
    start = null;
    if (event.cancelable) event.preventDefault(); // no second, simulated mouse click
  });
  element.addEventListener('touchcancel', () => { start = null; if (up) up(); });
  element.addEventListener('mousedown', event => {
    if (event.button !== 0) return;
    begin(at(event));
    const onMove = e => move(at(e), e);
    const onUp = () => {
      removeEventListener('mousemove', onMove);
      removeEventListener('mouseup', onUp);
      if (start && !moved && tap) tap(start.x, start.y);
      if (up) up();
      start = null;
    };
    addEventListener('mousemove', onMove);
    addEventListener('mouseup', onUp);
  });
  if (pinch) {
    element.addEventListener('wheel', event => {
      // A mouse wheel zooms where nothing scrolls; inside a scrolling page it needs Ctrl (or a pinch).
      if (!event.ctrlKey && element.closest('.page, .content:not(.fixed)')) return;
      event.preventDefault();
      const p = at(event);
      pinch(Math.exp(-event.deltaY / 200), p.x, p.y);
    }, { passive: false });
  }
}

/** A canvas that follows its element's size and the screen's resolution. */
class Sketch {
  constructor(className) {
    this.canvas = document.createElement('canvas');
    this.canvas.className = className;
    this.canvas.setAttribute('role', 'img');
    new ResizeObserver(() => this.draw()).observe(this.canvas);
    Sketch.all.add(new WeakRef(this));
  }

  draw() {
    const w = this.canvas.clientWidth, h = this.canvas.clientHeight, ratio = devicePixelRatio || 1;
    if (!w || !h) return;
    if (this.canvas.width !== Math.round(w * ratio) || this.canvas.height !== Math.round(h * ratio)) {
      this.canvas.width = Math.round(w * ratio);
      this.canvas.height = Math.round(h * ratio);
    }
    const c = this.canvas.getContext('2d');
    c.setTransform(ratio, 0, 0, ratio, 0, 0);
    c.clearRect(0, 0, w, h);
    c.font = '11px -apple-system, system-ui, sans-serif';
    c.textBaseline = 'alphabetic';
    this.paint(c, w, h);
  }
}
Sketch.all = new Set();
matchMedia('(prefers-color-scheme: dark)').addEventListener('change', () => {
  for (const ref of Sketch.all) {
    const sketch = ref.deref();
    if (sketch) sketch.draw(); else Sketch.all.delete(ref);
  }
});

// ---- The rocket

const INKS = {
  light: { BODY: '#0000f0', TUBE_FIN: '#0000c8', FIN: '#0000c8', LUG: '#0000b4', INTERNAL: '#aa0064', MASS: '#000000',
    RECOVERY: '#ff0000', POD: '#a0a0d7', BOOSTER: '#c6a3b8', OTHER: '#1a1e2e' },
  dark: { BODY: '#96afff', TUBE_FIN: '#96b8ff', FIN: '#96b8ff', LUG: '#8e99ee', INTERNAL: '#b58097', MASS: '#d2d2d2',
    RECOVERY: '#dc5a5a', POD: '#bebeeb', BOOSTER: '#d2b4c3', OTHER: '#e9ebf3' }
};

class RocketSketch extends Sketch {
  /** sheet: grid and rulers; marks: CG and CP; upright: the side view with the nose at the top. */
  constructor({ sheet = true, marks = true, upright = false, pick = null, fit = 'Fit' } = {}) {
    super('rocket');
    Object.assign(this, { sheet, marks, upright, fit, view: 'side', zoom: 1, panX: 0, panY: 0, showCp: true });
    if (!pick) return;
    gestures(this.canvas, {
      take: () => this.zoom > 1,
      drag: (dx, dy) => { this.panX += dx; this.panY += dy; this.draw(); },
      pinch: (factor, x, y) => {
        const next = Math.max(1, Math.min(10, this.zoom * factor)), k = next / this.zoom;
        const cx = this.area.x + this.area.w / 2, cy = this.area.y + this.area.h / 2;
        this.panX = (this.panX - (x - cx)) * k + (x - cx);
        this.panY = (this.panY - (y - cy)) * k + (y - cy);
        this.zoom = next;
        this.draw();
      },
      tap: (x, y) => {
        if (this.zoom > 1 && x > this.canvas.clientWidth - 56 && y > this.canvas.clientHeight - 48) this.reset();
        else pick(this.partAt(x, y));
      }
    });
  }

  set(figure, selected) {
    this.figure = figure;
    this.selected = selected;
    for (const view of ['side', 'back']) {
      for (const o of figure[view].outlines) o.path = o.path || new Path2D(o.d);
    }
    this.draw();
  }

  turned() { return this.upright && this.view === 'side'; }

  setView(view) { this.view = view; this.reset(); }

  reset() { this.zoom = 1; this.panX = this.panY = 0; this.draw(); }

  /** Exact hit first (the smallest outline wins), then a ring of 10 points for thin parts. */
  partAt(x, y) {
    if (!this.figure || !this.scale) return null;
    const c = RocketSketch.scratch = RocketSketch.scratch || document.createElement('canvas').getContext('2d');
    const find = (px, py) => {
      const a = (px - this.originX) / this.scale, b = (py - this.originY) / this.scale;
      const mx = this.turned() ? b : a, my = this.turned() ? -a : b;
      let best = null, size = Infinity;
      for (const o of this.figure[this.view].outlines) {
        if (o.box[2] * o.box[3] < size && c.isPointInPath(o.path, mx, my)) {
          best = o.id;
          size = o.box[2] * o.box[3];
        }
      }
      return best;
    };
    let id = find(x, y);
    for (let i = 0; !id && i < 8; i++) id = find(x + 10 * Math.cos(Math.PI * i / 4), y + 10 * Math.sin(Math.PI * i / 4));
    return id;
  }

  /** Where a part can be tapped, also when the position is a pixel off (used by the checks). */
  pointOf(id) {
    for (const o of this.figure[this.view].outlines) {
      if (o.id !== id) continue;
      for (let i = 1; i < 20; i++) for (let k = 1; k < 20; k++) {
        const mx = (o.box[0] + o.box[2] * i / 20) * this.scale, my = (o.box[1] + o.box[3] * k / 20) * this.scale;
        const x = this.originX + (this.turned() ? -my : mx), y = this.originY + (this.turned() ? mx : my);
        if ([[0, 0], [1, 1], [-1, -1], [1, -1], [-1, 1]].every(([dx, dy]) => this.partAt(x + 1.5 * dx, y + 1.5 * dy) === id)) return { x, y };
      }
    }
    return null;
  }

  extent(picture) {
    let x0 = Infinity, y0 = Infinity, x1 = -Infinity, y1 = -Infinity;
    for (const o of picture.outlines) {
      if (o.hit || (o.box[2] === 0 && o.box[3] === 0)) continue;
      x0 = Math.min(x0, o.box[0]); y0 = Math.min(y0, o.box[1]);
      x1 = Math.max(x1, o.box[0] + o.box[2]); y1 = Math.max(y1, o.box[1] + o.box[3]);
    }
    return x1 > x0 && y1 > y0 ? [x0, y0, x1 - x0, y1 - y0] : null;
  }

  fitted(picture) {
    const all = this.extent(picture) || picture.box;
    return this.turned() ? [-(all[1] + all[3]), all[0], all[3], all[2]] : all;
  }

  /** Keeps custom component colours readable on the sheet. */
  static visible(rgb, dark) {
    let parts = [(rgb >> 16) & 255, (rgb >> 8) & 255, rgb & 255];
    const light = 0.299 * parts[0] + 0.587 * parts[1] + 0.114 * parts[2];
    if (dark ? light < 110 : light > 190) parts = parts.map(v => Math.trunc((v + (dark ? 255 : 0)) / 2));
    return '#' + parts.map(v => v.toString(16).padStart(2, '0')).join('');
  }

  paint(c, width, height) {
    if (!this.figure) return;
    const picture = this.figure[this.view], box = this.fitted(picture), dark = isDark();
    const a = this.area = this.sheet ? { x: 30, y: 20, w: width - 30, h: height - 20 } : { x: 0, y: 0, w: width, h: height };
    if (!(box[2] > 0) || !(box[3] > 0) || a.w < 30 || a.h < 30) return;
    const limitX = a.w * (this.zoom - 1) / 2, limitY = a.h * (this.zoom - 1) / 2;
    this.panX = Math.max(-limitX, Math.min(limitX, this.panX));
    this.panY = Math.max(-limitY, Math.min(limitY, this.panY));
    const scale = this.scale = Math.min((a.w - 24) / box[2], (a.h - 24) / box[3]) * this.zoom;
    const ox = this.originX = a.x + a.w / 2 + this.panX - (box[0] + box[2] / 2) * scale;
    const oy = this.originY = a.y + a.h / 2 + this.panY - (box[1] + box[3] / 2) * scale;
    const major = niceStep(52 / scale), right = a.x + a.w, bottom = a.y + a.h;
    if (this.sheet) {
      c.fillStyle = css('sheet');
      c.fillRect(0, 0, width, height);
      c.strokeStyle = css('line');
      c.lineWidth = 0.5;
      c.beginPath();
      for (let mm = Math.ceil((a.x - ox) / scale / major) * major; ox + mm * scale <= right; mm += major) {
        c.moveTo(ox + mm * scale, a.y); c.lineTo(ox + mm * scale, bottom);
      }
      for (let mm = Math.ceil((a.y - oy) / scale / major) * major; oy + mm * scale <= bottom; mm += major) {
        c.moveTo(a.x, oy + mm * scale); c.lineTo(right, oy + mm * scale);
      }
      c.stroke();
    }
    c.save();
    c.beginPath();
    c.rect(a.x, a.y, a.w, a.h);
    c.clip();
    const inks = dark ? INKS.dark : INKS.light, orange = css('orange');
    c.save();
    c.translate(ox, oy);
    c.scale(scale, scale);
    if (this.turned()) c.rotate(Math.PI / 2);
    for (const o of picture.outlines) {
      if (o.hit) continue;
      const chosen = o.id === this.selected, color = o.color === null ? inks[o.ink] : RocketSketch.visible(o.color, dark);
      if (chosen || o.ink === 'BODY' || o.ink === 'FIN' || o.ink === 'TUBE_FIN') {
        c.fillStyle = chosen ? orange : color;
        c.globalAlpha = chosen ? 0.28 : 0.063;
        c.fill(o.path);
        c.globalAlpha = 1;
      }
      c.strokeStyle = chosen ? orange : color;
      c.lineWidth = (chosen ? 2.6 : 1.2) / scale;
      c.setLineDash(o.dashes.length > 1 ? o.dashes.map(v => v / scale) : []);
      c.stroke(o.path);
    }
    c.setLineDash([]);
    c.lineWidth = 1.2 / scale;
    for (const d of picture.motors) {
      const motor = new Path2D(d);
      c.fillStyle = dark ? 'rgba(0,0,0,.27)' : 'rgba(0,0,0,.39)';
      c.fill(motor);
      c.strokeStyle = dark ? 'rgba(255,255,255,.78)' : 'rgba(0,0,0,.78)';
      c.stroke(motor);
    }
    c.restore();
    if (this.view === 'side' && this.marks) {
      const s = this.figure.summary;
      this.mark(c, s.cgX, s.cgY, true);
      if (this.showCp) this.mark(c, s.cpX, s.cpY, false);
    }
    c.restore();
    if (this.sheet) this.rulers(c, width, height, major);
    if (this.zoom > 1) chip(c, this.fit, width - 52, height - 38, 44);
  }

  /** CG: blue and white quarters; CP: red ring with a dot (as on the desktop). */
  mark(c, x, y, cg) {
    if (x === null || y === null) return;
    const along = x * 1000 * this.scale, aside = y * 1000 * this.scale, r = 7, up = this.turned();
    const cx = this.originX + (up ? aside : along), cy = this.originY + (up ? along : -aside);
    const circle = radius => { c.beginPath(); c.arc(cx, cy, radius, 0, 2 * Math.PI); };
    const color = css(cg ? 'cg' : 'cp');
    c.fillStyle = '#fff';
    circle(r);
    c.fill();
    c.fillStyle = c.strokeStyle = color;
    if (cg) {
      for (const q of [0, 2]) {
        c.beginPath();
        c.moveTo(cx, cy);
        c.arc(cx, cy, r, q * Math.PI / 2, (q + 1) * Math.PI / 2);
        c.fill();
      }
      c.lineWidth = 1.2;
      circle(r);
      c.stroke();
    } else {
      c.lineWidth = 1.5;
      circle(r - 0.75);
      c.stroke();
      circle(4);
      c.fill();
    }
    // The names on opposite sides, so that they cannot meet.
    const label = cg ? 'CG' : 'CP', wide = c.measureText(label).width, sign = cg ? -1 : 1;
    const left = up ? cx + sign * (r + 4 + wide / 2) - wide / 2 : cx - wide / 2, base = up ? cy + 4 : cg ? cy - r - 5 : cy + r + 13;
    c.globalAlpha = 0.8;
    c.fillStyle = css('surface');
    c.fillRect(left - 2, base - 10, wide + 4, 12);
    c.globalAlpha = 1;
    c.fillStyle = color;
    c.fillText(label, left, base);
  }

  rulers(c, width, height, major) {
    const a = this.area, minor = major / 5;
    c.fillStyle = css('field');
    c.fillRect(0, 0, width, a.y);
    c.fillRect(0, 0, a.x, height);
    c.font = '9.5px -apple-system, system-ui, sans-serif';
    c.fillStyle = c.strokeStyle = css('dim');
    c.lineWidth = 0.8;
    const ticks = (origin, from, to, paint) => {
      for (let i = Math.ceil((from - origin) / this.scale / minor) - 5; origin + i * minor * this.scale <= to; i++) {
        paint(origin + i * minor * this.scale, ((i % 5) + 5) % 5 === 0, i * minor);
      }
    };
    c.save();
    c.beginPath(); c.rect(a.x, 0, a.w, a.y); c.clip();
    ticks(this.originX, a.x, width, (x, big, mm) => {
      c.beginPath(); c.moveTo(x, a.y - (big ? 9 : 4)); c.lineTo(x, a.y); c.stroke();
      if (!big || x < a.x) return;
      const text = tickText(mm, major), wide = c.measureText(text).width;
      c.fillText(text, x + 3 + wide < width - 4 ? x + 3 : x - 3 - wide, 10);
    });
    c.restore();
    c.save();
    c.beginPath(); c.rect(0, a.y, a.x, a.h); c.clip();
    ticks(this.originY, a.y, height, (y, big, mm) => {
      c.beginPath(); c.moveTo(a.x - (big ? 9 : 4), y); c.lineTo(a.x, y); c.stroke();
      if (big && y > a.y + 12) c.fillText(tickText(this.turned() ? mm : -mm, major), 3, y - 2);
    });
    c.restore();
    c.fillStyle = css('field');
    c.fillRect(0, 0, a.x, a.y);
    c.fillStyle = css('dim');
    c.fillText('mm', 6, 13);
  }
}

function chip(c, text, x, y, w) {
  c.fillStyle = css('tone');
  c.beginPath();
  c.roundRect(x, y, w, 30, 10);
  c.fill();
  c.fillStyle = css('on-tone');
  c.font = '12px -apple-system, system-ui, sans-serif';
  c.textAlign = 'center';
  c.fillText(text, x + w / 2, y + 19);
  c.textAlign = 'left';
}

// ---- The plot

// Every pair was tested for colour-blind readers (light), or with the dashes (dark).
const PLOT = {
  light: ['#5598e7', '#eda100', '#c2378f', '#008300', '#6250d6', '#e87ba4'],
  dark: ['#3987e5', '#c98500', '#e66767', '#199e70', '#6c5ce0', '#d03b3b'],
  dashes: [[], [], [], [10, 4], [3, 3], [10, 3, 3, 3]]
};

/** Variables with the same unit share a panel; other units get their own below, on the same time axis. */
class PlotSketch extends Sketch {
  constructor(showAll) {
    super('plot');
    this.showAll = showAll;
    this.lines = [];
    this.events = [];
    this.marks = [];
    gestures(this.canvas, {
      take: (dx, dy) => Math.abs(dx) > Math.abs(dy),
      drag: (dx, dy, x) => {
        if (this.zoomed()) this.window(this.from - dx / (this.right - this.left) * (this.to - this.from), this.to - this.from);
        else this.read(x);
      },
      pinch: (factor, x) => {
        if (!(this.right > this.left)) return;
        const share = Math.max(0, Math.min(1, (x - this.left) / (this.right - this.left))), span = this.to - this.from;
        const next = Math.max(this.end / 60, Math.min(this.end, span / factor));
        this.window(this.from + share * (span - next), next);
      },
      tap: (x, y) => {
        const b = this.button;
        if (b && this.zoomed() && x >= b.x - 8 && x <= b.x + b.w + 8 && y >= b.y - 8 && y <= b.y + 38) this.window(0, this.end);
        else this.read(x);
      }
    });
  }

  /** lines: {name, unit, values, before, color}; the time of this and the previous run; events. */
  set(time, timeBefore, lines, events) {
    const last = list => list.length ? list[list.length - 1] : 0;
    const end = Math.max(last(time), last(timeBefore));
    if (time !== this.time) { this.from = 0; this.to = end; this.cursor = null; }
    Object.assign(this, { time, timeBefore, lines, events, end });
    this.panels = [];
    for (const line of lines) {
      let panel = this.panels.find(p => p.unit === line.unit);
      if (!panel) this.panels.push(panel = { unit: line.unit, lines: [] });
      panel.lines.push(line);
    }
    const most = line => line.values.reduce((m, v) => v !== null && v > m ? v : m, -Infinity);
    this.canvas.setAttribute('aria-label', lines.map(l => `${l.name} max ${PlotSketch.number(most(l))} ${l.unit}`).join(', '));
    this.draw();
  }

  static height(lines) { return 130 + 130 * new Set(lines.map(l => l.unit)).size; }

  static number(v) { return String(Math.round(v * 100) / 100); }

  zoomed() { return this.end / (this.to - this.from) > 1.001; }

  window(from, span) {
    this.from = Math.max(0, Math.min(this.end - span, from));
    this.to = this.from + span;
    this.draw();
  }

  read(x) {
    this.cursor = this.from + Math.max(0, Math.min(1, (x - this.left) / (this.right - this.left))) * (this.to - this.from);
    this.draw();
  }

  nearest(time) {
    let low = 0, high = this.time.length - 1;
    while (high - low > 1) {
      const mid = (low + high) >> 1;
      if (this.time[mid] < time) low = mid; else high = mid;
    }
    return time - this.time[low] < this.time[high] - time ? low : high;
  }

  x(time) { return this.left + (this.right - this.left) * (time - this.from) / (this.to - this.from); }

  color(line) { return (isDark() ? PLOT.dark : PLOT.light)[line.color]; }

  scale(panel, height) {
    let min = Infinity, max = -Infinity;
    for (const line of panel.lines) {
      for (const [time, values] of [[this.time, line.values], [this.timeBefore, line.before]]) {
        const n = Math.min(time.length, values.length);
        for (let i = 0; i < n; i++) {
          if (values[i] === null || time[Math.min(n - 1, i + 1)] < this.from || time[Math.max(0, i - 1)] > this.to) continue;
          min = Math.min(min, values[i]);
          max = Math.max(max, values[i]);
        }
      }
    }
    if (!(max >= min)) { min = 0; max = 1; }
    if (min > 0 && min < 0.5 * max) min = 0;
    if (max < 0 && max > 0.5 * min) max = 0;
    if (max - min < 1e-9) { min -= 1; max += 1; }
    panel.step = niceStep((max - min) / Math.max(2, Math.min(5, height / 34)));
    panel.low = Math.floor(min / panel.step + 1e-6) * panel.step;
    panel.high = Math.ceil(max / panel.step - 1e-6) * panel.step;
    if (!(panel.high > panel.low)) panel.high = panel.low + panel.step;
  }

  /** Line samples, names and (at the cursor) values; returns the number of rows. */
  titles(c, panel, width, base, paint) {
    const reading = this.cursor !== null && this.cursor >= this.from && this.cursor <= this.to;
    const index = reading ? this.nearest(this.cursor) : 0;
    let at = 44, rows = 1;
    for (const line of panel.lines) {
      const rest = line.unit ? ` (${line.unit})` : '', value = reading ? line.values[index] : null;
      const text = line.name + (value === null || value === undefined ? rest : `  ${PlotSketch.number(value)} ${line.unit}`.trimEnd());
      const wide = 21 + Math.max(c.measureText(text).width, c.measureText(line.name + rest).width);
      if (at > 44 && at + wide > width - 4) { at = 44; rows++; }
      if (paint) {
        const y = base + (rows - 1) * 15;
        c.fillStyle = css('surface');
        c.fillRect(at - 2, y - 12, wide + 6, 16);
        this.pen(c, panel, line);
        c.beginPath(); c.moveTo(at, y - 4); c.lineTo(at + 16, y - 4); c.stroke();
        c.setLineDash([]);
        c.fillStyle = css('ink');
        c.fillText(text, at + 21, y);
      }
      at += wide + 12;
    }
    return rows;
  }

  pen(c, panel, line) {
    c.strokeStyle = this.color(line);
    c.lineWidth = 2;
    c.lineJoin = 'round';
    c.setLineDash(panel.lines.length > 1 ? PLOT.dashes[line.color] : []);
  }

  curve(c, panel, time, values) {
    c.beginPath();
    let open = false;
    const n = Math.min(time.length, values.length);
    for (let i = 0; i < n; i++) {
      if (values[i] === null) { open = false; continue; }
      const x = this.x(time[i]), y = panel.bottom - (panel.bottom - panel.top) * (values[i] - panel.low) / (panel.high - panel.low);
      if (open) c.lineTo(x, y); else c.moveTo(x, y);
      open = true;
    }
    c.stroke();
  }

  paint(c, width, height) {
    if (!this.time || this.time.length < 2 || !this.panels.length || !(this.to > this.from)) return;
    const row = 15, axis = 19, gap = 10, eventRows = Math.min(5, this.events.length) * row;
    let titles = 0;
    for (const p of this.panels) titles += p.title = this.titles(c, p, width, 0, false) * row + 6;
    const each = (height - eventRows - axis - titles - (this.panels.length - 1) * gap) / this.panels.length;
    if (each < 20) return;
    let y = 0, wide = 0;
    for (const p of this.panels) {
      p.start = y;
      p.top = y + p.title;
      p.bottom = p.top + each;
      y = p.bottom + gap;
      this.scale(p, each);
      for (let v = p.low; v <= p.high + p.step / 2; v += p.step) wide = Math.max(wide, c.measureText(tickText(v, p.step)).width);
    }
    this.left = wide + 8;
    this.right = width - 10;
    if (this.right <= this.left) return;
    const bottom = this.panels[this.panels.length - 1].bottom;
    const step = niceStep((this.to - this.from) / Math.min(7, (this.right - this.left) / 50));
    const times = [];
    for (let t = Math.ceil(this.from / step - 1e-6) * step; t <= this.to + step * 1e-6; t += step) times.push(t);
    c.strokeStyle = css('line');
    c.lineWidth = 0.7;
    for (const t of times) for (const p of this.panels) { c.beginPath(); c.moveTo(this.x(t), p.top); c.lineTo(this.x(t), p.bottom); c.stroke(); }
    this.drawEvents(c, width, bottom, axis, row);
    times.forEach((t, i) => {
      const text = tickText(t, step) + (i === times.length - 1 ? ' s' : ''), half = c.measureText(text).width / 2;
      const center = Math.min(this.x(t), width - half);
      c.fillStyle = css('surface');
      c.fillRect(center - half - 1, bottom + 4, 2 * half + 2, 13);
      c.fillStyle = css('dim');
      c.fillText(text, center - half, bottom + row);
    });
    for (const p of this.panels) {
      c.lineWidth = 0.7;
      for (let v = p.low; v <= p.high + p.step / 2; v += p.step) {
        const at = p.bottom - (p.bottom - p.top) * (v - p.low) / (p.high - p.low), text = tickText(v, p.step);
        c.strokeStyle = css(Math.abs(v) < p.step * 1e-6 ? 'dim' : 'line');
        c.beginPath(); c.moveTo(this.left, at); c.lineTo(this.right, at); c.stroke();
        c.fillStyle = css('dim');
        c.fillText(text, this.left - 5 - c.measureText(text).width, at + 4);
      }
      c.save();
      c.beginPath(); c.rect(this.left, p.top - 2, this.right - this.left, p.bottom - p.top + 4); c.clip();
      for (const line of p.lines) {
        c.strokeStyle = css('off');
        c.lineWidth = 1.3;
        c.setLineDash([]);
        if (line.before.length) this.curve(c, p, this.timeBefore, line.before);
      }
      for (const line of p.lines) {
        this.pen(c, p, line);
        this.curve(c, p, this.time, line.values);
      }
      c.restore();
      c.setLineDash([]);
      this.titles(c, p, width, p.start + 12, true);
    }
    if (this.cursor !== null && this.cursor >= this.from && this.cursor <= this.to) {
      const index = this.nearest(this.cursor), x = this.x(this.time[index]);
      c.strokeStyle = css('ink');
      c.lineWidth = 1;
      c.beginPath(); c.moveTo(x, this.panels[0].top); c.lineTo(x, bottom); c.stroke();
      for (const p of this.panels) for (const line of p.lines) {
        const v = line.values[index];
        if (v === null || v === undefined) continue;
        c.fillStyle = this.color(line);
        c.beginPath();
        c.arc(x, p.bottom - (p.bottom - p.top) * (v - p.low) / (p.high - p.low), 4, 0, 2 * Math.PI);
        c.fill();
      }
      const text = this.time[index].toFixed(2) + ' s', w = c.measureText(text).width + 10;
      const left = Math.max(0, Math.min(width - w, x - w / 2));
      c.fillStyle = css('ink');
      c.beginPath(); c.roundRect(left, bottom + 2, w, 16, 5); c.fill();
      c.fillStyle = css('surface');
      c.fillText(text, left + 5, bottom + 14);
    }
    this.button = null;
    if (this.zoomed()) {
      c.font = '12px -apple-system, system-ui, sans-serif';
      const w = c.measureText(this.showAll).width + 20;
      this.button = { x: this.right - w, y: this.panels[0].top + 4, w };
      chip(c, this.showAll, this.button.x, this.button.y, w);
    }
  }

  /**
   * Dashed lines through every panel, the ejection stronger, with their names and times below the
   * time axis. From the last event on, each takes the first row that is free.
   */
  drawEvents(c, width, bottom, axis, row) {
    const taken = [];
    this.marks = [];
    const shown = this.events.filter(e => e.time >= this.from && e.time <= this.to);
    for (const event of shown.slice().reverse()) {
      const x = this.x(event.time), color = css(event.ejection ? 'orange' : 'dim');
      c.font = (event.ejection ? 'bold ' : '') + '11px -apple-system, system-ui, sans-serif';
      const text = `${event.label} ${event.time.toFixed(2)} s`, wide = c.measureText(text).width;
      const left = Math.max(0, Math.min(width - wide - 2, x - wide / 2));
      let at = 0;
      while (at < 5 && taken.some(t => t.at === at && left < t.right + 8 && t.left < left + wide + 8)) at++;
      const free = at < 5 && at < this.events.length, base = bottom + axis + at * row;
      c.strokeStyle = color;
      c.lineWidth = event.ejection ? 1.8 : 1;
      c.setLineDash(event.ejection ? [6, 4] : [2, 3]);
      c.beginPath(); c.moveTo(x, this.panels[0].top); c.lineTo(x, free ? base : bottom); c.stroke();
      c.setLineDash([]);
      if (!free) continue;
      taken.push({ at, left, right: left + wide });
      this.marks.push({ text, left, right: left + wide, row: at });
      c.fillStyle = css('surface');
      c.fillRect(left - 2, base, wide + 4, row);
      c.fillStyle = event.ejection ? css('warn') : css('dim');
      c.fillText(text, left, base + 12);
    }
    c.font = '11px -apple-system, system-ui, sans-serif';
  }
}

// ---- The outline of freeform fins

class FinSketch extends Sketch {
  constructor(points, flat, body, changed) {
    super('fin');
    Object.assign(this, { points, flat, body, changed, chosen: points.length > 2 ? 1 : 0, held: -1 });
    gestures(this.canvas, {
      down: (x, y) => {
        let best = -1, near = 28;
        this.points.forEach((p, i) => {
          const d = Math.hypot(this.sx(p[0]) - x, this.sy(p[1]) - y);
          if (d < near) { best = i; near = d; }
        });
        this.held = best;
        if (best >= 0) { this.chosen = best; this.frozen = this.frame; this.changed(); this.draw(); }
        return best >= 0;
      },
      drag: (dx, dy, x, y) => {
        if (this.held > 0) this.move(this.held, (x - this.ox) / this.k, (this.oy - y) / this.k);
      },
      up: () => { this.held = -1; this.frozen = null; this.draw(); }
    });
  }

  last(i) { return i === this.points.length - 1; }

  /** Half-millimetre steps; the first point is fixed and the last one stays on a tube. */
  move(i, x, y, exact) {
    if (i === 0) return;
    const snap = v => exact ? v : Math.round(v * 2) / 2;
    this.points[i] = [snap(x), this.last(i) && this.flat ? 0 : snap(y)];
    this.changed();
    this.draw();
  }

  sx(x) { return this.ox + x * this.k; }

  sy(y) { return this.oy - y * this.k; }

  paint(c, width, height) {
    // While a point is dragged, the scale stays as it was.
    if (!this.frozen) {
      const xs = this.points.map(p => p[0]), ys = this.points.map(p => p[1]);
      this.frame = { x0: Math.min(...xs), x1: Math.max(...xs), y0: Math.min(0, ...ys), y1: Math.max(...ys) };
    }
    const f = this.frozen || this.frame;
    this.k = Math.min((width - 70) / Math.max(1, f.x1 - f.x0), (height - 100) / Math.max(1, f.y1 - f.y0));
    this.ox = (width - (f.x1 - f.x0) * this.k) / 2 - f.x0 * this.k;
    this.oy = height - 56 + f.y0 * this.k;
    const step = niceStep(30 / this.k);
    c.strokeStyle = css('line');
    c.lineWidth = 0.5;
    c.beginPath();
    for (let v = Math.ceil(-this.ox / this.k / step) * step; this.sx(v) < width; v += step) { c.moveTo(this.sx(v), 0); c.lineTo(this.sx(v), height); }
    for (let v = Math.ceil((this.oy - height) / this.k / step) * step; this.sy(v) > 0; v += step) { c.moveTo(0, this.sy(v)); c.lineTo(width, this.sy(v)); }
    c.stroke();
    if (this.flat) {
      c.fillStyle = css('tone');
      c.fillRect(0, this.oy, width, height - this.oy);
      c.fillStyle = css('on-tone');
      c.textAlign = 'center';
      c.fillText(this.body, width / 2, Math.min(height - 12, this.oy + 34));
      c.textAlign = 'left';
    }
    c.beginPath();
    this.points.forEach((p, i) => i ? c.lineTo(this.sx(p[0]), this.sy(p[1])) : c.moveTo(this.sx(p[0]), this.sy(p[1])));
    c.closePath();
    c.fillStyle = c.strokeStyle = css('primary');
    c.globalAlpha = 0.14;
    c.fill();
    c.globalAlpha = 1;
    c.lineWidth = 2;
    c.stroke();
    this.points.forEach((p, i) => {
      c.beginPath();
      c.arc(this.sx(p[0]), this.sy(p[1]), i === this.chosen ? 10 : 7, 0, 2 * Math.PI);
      c.fillStyle = i === this.chosen ? css('orange') : i === 0 ? css('off') : css('primary');
      c.fill();
      c.strokeStyle = css('surface');
      c.stroke();
    });
  }
}
