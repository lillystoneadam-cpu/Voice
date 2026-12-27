"""Pull walkable ways and points of interest around Cadair Idris out of the Geofabrik Wales extract (OpenStreetMap, ODbL)."""
import json, sys
import osmium

S, W, N, E = 52.645, -4.035, 52.760, -3.800
KEEP = ('highway', 'name', 'access', 'foot', 'sac_scale', 'trail_visibility', 'surface', 'designation', 'sidewalk', 'tunnel', 'service', 'motorroad')
inside = lambda la, lo: S <= la <= N and W <= lo <= E

def poi(t):
    if t.get('waterway') == 'waterfall': return 'waterfall'
    if t.get('natural') in ('peak', 'saddle', 'cave_entrance') and 'name' in t: return t['natural']
    if t.get('natural') == 'water' and 'name' in t: return 'water'
    if t.get('tourism') in ('viewpoint', 'attraction', 'information', 'museum', 'picnic_site') and ('name' in t or t['tourism'] == 'viewpoint'): return t['tourism']
    if 'historic' in t and 'name' in t: return 'historic'
    if t.get('amenity') in ('parking', 'toilets', 'shelter', 'cafe', 'pub'): return t['amenity']

class H(osmium.SimpleHandler):
    def __init__(self):
        super().__init__(); self.ways = []; self.pois = []
    def add(self, o, la, lo):
        t = dict((x.k, x.v) for x in o.tags); k = poi(t)
        if k: self.pois.append([k, t.get('name', ''), round(la, 6), round(lo, 6), t.get('ele', ''), t.get('access', '')])
    def node(self, n):
        if len(n.tags) and inside(n.location.lat, n.location.lon): self.add(n, n.location.lat, n.location.lon)
    def way(self, w):
        hw = w.tags.get('highway')
        if not hw and not len(w.tags): return
        try: c = [(n.ref, n.location.lat, n.location.lon) for n in w.nodes]
        except osmium.InvalidLocationError: return
        if not any(inside(a, b) for _, a, b in c): return
        if hw: self.ways.append([w.id, {k: w.tags[k] for k in KEEP if k in w.tags}, [[r, round(a, 6), round(b, 6)] for r, a, b in c]])
        else: self.add(w, sum(x[1] for x in c) / len(c), sum(x[2] for x in c) / len(c))

h = H(); h.apply_file(sys.argv[1], locations=True)
json.dump(dict(ways=h.ways, pois=h.pois), open(sys.argv[2], 'w'), ensure_ascii=False, separators=(',', ':'))
print(len(h.ways), 'ways', len(h.pois), 'points')
