/* Turns a night's log into a score and plain reasons. No screen code in here, so it can be tested on its own. */
(function (root) {
  const M = { t: 0, avg: 1, floor: 2, peak: 3, moves: 4, snore: 5, dead: 6, lux: 7, bump: 8, phone: 9, hpa: 10 };
  const mins = ms => Math.round(ms / 60000);
  const dur = m => { m = Math.round(m); const h = Math.floor(m / 60), r = m % 60; return h ? h + 'h ' + String(r).padStart(2, '0') + 'm' : r + ' min'; };
  const clock = t => { const d = new Date(t); return String(d.getHours()).padStart(2, '0') + ':' + String(d.getMinutes()).padStart(2, '0'); };
  const plural = (n, a, b) => n + ' ' + (n === 1 ? a : b || a + 's');
  const overlap = (a, b, c, d) => Math.max(0, Math.min(b, d) - Math.max(a, c));
  /* minutes after 6pm, so bedtimes either side of midnight compare properly */
  const evening = t => { const d = new Date(t); return ((d.getHours() * 60 + d.getMinutes()) - 1080 + 1440) % 1440; };

  function shape(n) {
    const m = n.m || [], base = Math.min(...m.map(x => x[M.lux]).filter(x => x >= 0), 1e9);
    const rows = m.map((x, i) => {
      const t = n.start + x[M.t] * 1000, lit = x[M.lux] >= 0 && x[M.lux] > Math.max(base + 4, base * 3);
      const loud = (n.e || []).filter(e => e.type !== 'snore' && e.peak >= 16 && e.t0 >= t - 60000 && e.t0 < t).length;
      const stir = Math.min(10, x[M.moves] * 1.6 + x[M.bump] * 1.5 + loud * 2 + (x[M.phone] >= 5 ? 8 : 0) + Math.max(0, x[M.peak] - 18) / 8);
      return { t, stir, lit, lux: x[M.lux], phone: x[M.phone], moves: x[M.moves], snore: x[M.snore], peak: x[M.peak], dead: x[M.dead], hpa: x[M.hpa], up: x[M.phone] >= 5 };
    });
    const end = n.end || (rows.length ? rows[rows.length - 1].t : n.start);
    let on = 0; const busy = r => r.up || r.stir >= 4;
    while (on < rows.length) { const w = rows.slice(on, on + 10); if (w.length < 10 || (!w.some(r => r.up) && w.filter(busy).length <= 1)) break; on++; }
    let off = rows.length - 1;
    while (off > on + 10) { const w = rows.slice(Math.max(0, off - 11), off + 1); if (!(w.some(r => r.up) || w.filter(busy).length >= 5)) break; off--; }
    const asleep = rows[on] ? rows[on].t - (on ? 0 : 60000) : n.start, awake = rows[off] ? Math.max(asleep, rows[off].t) : end;
    const mid = rows.slice(on, off + 1), wakes = [];
    mid.forEach(r => { if (!r.up && !(r.lit && r.stir >= 3)) return; const w = wakes[wakes.length - 1]; if (w && r.t - w.to <= 5 * 60000) w.to = r.t; else wakes.push({ from: r.t - 60000, to: r.t }); });
    const lost = wakes.reduce((s, w) => s + mins(w.to - w.from), 0);
    return { rows, end, asleep, awake, wakes, lost, slept: Math.max(0, mins(awake - asleep) - lost), settle: Math.max(0, mins(asleep - n.start)), mid };
  }

  function judge(n, prefs, past) {
    prefs = prefs || {}; const nm = Object.assign({ you: 'You', partner: 'Partner', pet: 'Pet' }, prefs.names), goal = prefs.goal || 7.5;
    const s = shape(n), ev = (n.e || []).filter(e => e.who !== 'other' || e.type !== 'snore'), why = [], also = [];
    const add = (key, cost, title, text) => { cost = Math.round(cost); if (cost > 0) why.push({ key, cost, title, text }); };
    const inSleep = e => overlap(e.t0, Math.max(e.t1, e.t0 + 1000), s.asleep, s.awake) > 0;
    const snores = ev.filter(e => e.type === 'snore'), sum = who => mins(snores.filter(e => (e.who || '') === who).reduce((a, e) => a + e.t1 - e.t0, 0));
    const snore = { you: sum('you'), partner: sum('partner'), pet: sum('pet'), unknown: sum('') };
    const short = goal * 60 - s.slept;
    if (short > 20) add('short', Math.min(38, short / 5), 'Not enough hours', dur(s.slept) + ' asleep, ' + dur(short) + ' under your ' + goal + '-hour target.');
    if (s.settle > 25) add('settle', Math.min(10, (s.settle - 20) / 4), 'Slow to settle', dur(s.settle) + ' from lights out until the room went quiet.');
    if (s.wakes.length) add('wakes', Math.min(24, s.wakes.length * 4 + s.lost / 5), 'Up in the night', plural(s.wakes.length, 'time') + ' on your phone or with a light on, ' + dur(s.lost) + ' in all. ' + s.wakes.slice(0, 3).map(w => clock(w.from)).join(', ') + '.');
    const rest = s.mid.filter(r => r.stir >= 4 && !r.up).length, share = s.mid.length ? rest / s.mid.length : 0;
    if (share > .06) add('restless', Math.min(11, (share - .04) * 70), 'A restless room', plural(rest, 'minute') + ' with rustling or knocks. From the bedside table I can’t say who was moving.');
    if (snore.you >= 10) add('snoreYou', Math.min(15, snore.you / 9), nm.you + ' snored', dur(snore.you) + ' of it. Snoring tends to make your own sleep shallower too.');
    if (snore.partner >= 10) add('snorePartner', Math.min(15, snore.partner / 8), nm.partner + ' snored', dur(snore.partner) + ', loudest at ' + clock(top(snores.filter(e => e.who === 'partner')).t0) + '.');
    if (snore.pet >= 10) add('snorePet', Math.min(8, snore.pet / 12), nm.pet + ' snored', dur(snore.pet) + ' of it.');
    if (snore.unknown >= 10) add('snore', Math.min(13, snore.unknown / 10), 'Snoring, not yet named', dur(snore.unknown) + '. Play a clip and tell me who it was.');
    const pet = ev.filter(e => e.type === 'pet' && inSleep(e) && e.who === 'pet'); if (pet.length) add('pet', Math.min(12, pet.length * 2.2), nm.pet + ' was at it', plural(pet.length, 'outburst') + ', first at ' + clock(pet[0].t0) + '.');
    const bang = ev.filter(e => ['noise', 'thud', 'cough'].includes(e.type) && e.peak >= 20 && inSleep(e)); if (bang.length > 1) add('noise', Math.min(9, bang.length * 1.2), 'Noises in the night', bang.length + ' sudden sounds well above the quiet, the loudest at ' + clock(top(bang).t0) + '.');
    const lit = s.mid.slice(0, Math.max(0, s.mid.length - 30)).filter(r => r.lit && !r.up).length; if (lit > 8) add('light', Math.min(7, lit / 9), 'Light in the room', dur(lit) + ' brighter than the rest of the night while you were asleep.');
    const beds = (past || []).filter(p => p.id !== n.id && p.id < n.id && p.sum && p.sum.bed != null).slice(0, 14).map(p => p.sum.bed);
    if (beds.length >= 4) { const u = beds.slice().sort((a, b) => a - b)[beds.length >> 1], d = evening(n.start) - u; if (Math.abs(d) > 75) add('late', Math.min(8, Math.abs(d) / 20), (d > 0 ? 'Later' : 'Earlier') + ' than usual', dur(Math.abs(d)) + (d > 0 ? ' past' : ' before') + ' your normal lights out.'); }
    why.sort((a, b) => b.cost - a.cost);

    const pauses = snores.reduce((a, e) => a.concat((e.pauses || []).map(p => ({ t: p[0], ms: p[1], who: e.who }))), []);
    const c = n.ctx || {};
    if (c.screenMin >= 20) also.push(dur(c.screenMin) + ' of screen in the last hour' + (c.topApp ? ', mostly ' + c.topApp : '') + '.');
    if (c.steps >= 0) also.push(c.steps.toLocaleString('en-GB') + ' steps that day.');
    const hp = s.rows.map(r => r.hpa).filter(x => x > 800); if (hp.length > 60) { const d = hp[hp.length - 1] - hp[0]; if (d <= -4) also.push('Air pressure fell ' + Math.abs(d).toFixed(0) + ' hPa overnight, which usually means wind or rain coming in.'); }
    const dead = s.rows.filter(r => r.dead > 50).length; if (dead > 3) also.push('Another app had the microphone for ' + dur(dead) + ', so I heard nothing then.');
    const nMin = s.rows.length, enough = nMin >= 60;
    const score = enough ? Math.max(5, 100 - why.reduce((a, w) => a + w.cost, 0)) : null;
    const word = !enough ? 'Too short to judge.' : score >= 85 ? 'A good night.' : score >= 70 ? 'A decent night.' : score >= 50 ? 'A broken night.' : 'A rough one.';
    const line = !enough ? 'It needs about an hour to say anything useful.' : !why.length ? 'Nothing stood in the way of it.' : (score >= 85 ? 'Only mark against it: ' : 'Mostly down to ') + ({ short: 'too few hours', settle: 'a slow start', wakes: 'being up in the night', restless: 'a restless room', snoreYou: (nm.you === 'You' ? 'your' : nm.you + '’s') + ' snoring', snorePartner: (nm.partner === 'Partner' ? 'your partner’s' : nm.partner + '’s') + ' snoring', snorePet: (nm.pet === 'Pet' ? 'the pet' : nm.pet) + ' snoring', snore: 'snoring', pet: nm.pet === 'Pet' ? 'the pet' : nm.pet, noise: 'noise', light: 'light', late: 'an odd bedtime' })[why[0].key] + '.';
    return Object.assign(s, { score, word, line, why, also, snore, pauses, petN: pet.length, bang: bang.length, bed: evening(n.start), ev, tags: c.tags || [] });
  }
  const top = a => a.reduce((x, e) => e.peak > x.peak ? e : x, a[0]);
  const brief = (n, j) => ({ v: 1, start: n.start, end: j.end, asleep: j.asleep, awake: j.awake, slept: j.slept, score: j.score, bed: j.bed, tags: j.tags, feel: n.feel || 0, snore: j.snore, pauses: j.pauses.length, petN: j.petN, wakes: j.wakes.length, screen: (n.ctx || {}).screenMin, why: j.why.slice(0, 2).map(w => w.title), key: j.why[0] && j.why[0].key });

  /* What goes with your better and worse nights. Needs three of each before it says anything. */
  function patterns(log, prefs) {
    const s = log.map(x => x.sum).filter(x => x && x.score != null), out = [], mean = a => a.reduce((x, y) => x + y, 0) / a.length;
    const test = (name, f) => { const a = s.filter(f), b = s.filter(x => !f(x)); if (a.length < 3 || b.length < 3) return; const x = a.map(q => q.score), y = b.map(q => q.score), d = mean(x) - mean(y), v = z => { const m = mean(z); return z.reduce((p, q) => p + (q - m) ** 2, 0) / Math.max(1, z.length - 1); }, se = Math.sqrt(v(x) / x.length + v(y) / y.length) || 1; if (Math.abs(d) >= 4 && Math.abs(d) > 1.3 * se) out.push({ name, d: Math.round(d), n: a.length, m: b.length, sure: Math.abs(d) > 2.4 * se && a.length >= 6 && b.length >= 6 }); };
    new Set(s.flatMap(x => x.tags || [])).forEach(t => test(t, x => (x.tags || []).includes(t)));
// snoring already counts against the score, so comparing it here would only repeat that
    if (s.filter(x => x.screen != null).length >= 6) test('30 min or more of screen before bed', x => x.screen >= 30);
    test('Lights out after midnight', x => x.bed >= 360); test('Weekend nights', x => [5, 6].includes(new Date(x.start - 6 * 3600000).getDay()));
    return out.sort((a, b) => Math.abs(b.d) - Math.abs(a.d));
  }
  root.Logic = { shape, judge, brief, patterns, dur, clock, plural, evening, M };
})(typeof module === 'object' ? module.exports : window);
