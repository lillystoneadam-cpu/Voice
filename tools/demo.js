/* Made-up nights, for tests and for previewing the screens on a computer. Not shipped in the app. */
(function (root) {
  function night(start, o) {
    let s = 9 + (start % 97), r = () => (s = (s * 16807) % 2147483647) / 2147483647; r(); r();
    const N = Math.round(o.hours * 60), m = [], e = []; let id = 0; const ev = (type, at, len, peak, who, x) => e.push(Object.assign({ id: id++, type, t0: start + at * 60000, t1: start + at * 60000 + len * 1000, peak, n: 3, who, conf: who ? .7 : 0, clip: true, clipSec: 11, pauses: [] }, x));
    const span = (who, l) => (l || []).forEach(([a, b, p]) => ev('snore', a, (b - a) * 60, 18 + Math.round(r() * 14), who, { n: Math.round((b - a) * 14), period: 4.2, pauses: (p || []).map((x, i) => [start + (a + 5 + i * 6) * 60000, x * 1000]) }));
    span('partner', o.partner); span('you', o.you); span('', o.unknown);
    (o.pet || []).forEach(a => ev('pet', a, 6, 27, 'pet')); (o.bang || []).forEach(a => ev(r() > .5 ? 'thud' : 'noise', a, 2, 25, '')); (o.cough || []).forEach(a => ev('cough', a, 3, 24, ''));(o.talk || []).forEach(a => ev('voice', a, 14, 19, '', { clip: false }));
    for (let i = 1; i <= N; i++) {
      const f = i <= (o.fidget || 4) || i > N - 3, up = (o.up || []).includes(i) || i > N - (o.tail || 0), sn = e.some(x => x.type === 'snore' && i * 60000 + start > x.t0 && i * 60000 + start <= x.t1);
      m.push([i * 60, -61, -66, sn ? 24 : up ? 22 : 6 + Math.round(r() * 5), f ? 3 + Math.round(r() * 3) : up ? 4 : r() > .93 ? 1 + Math.round(r() * 2) : 0, sn ? 55 : 0, 0, up ? 9 : i > N - 40 ? 1.2 : .1, up ? 1 : 0, up ? 35 : 0, 1008 - i / 90]);
    }
    return { id: String(start), start, end: start + N * 60000, m, e: e.sort((a, b) => a.t0 - b.t0), ctx: Object.assign({ tags: [] }, o.ctx) };
  }
  root.night = night;
})(typeof module === 'object' ? module.exports : (window.Demo = {}));
