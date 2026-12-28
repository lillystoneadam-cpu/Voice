# Cadair Trails

Offline Android walking map for Cadair Idris and Dolgellau. The map, routes and places are built in. Tap any place for the quickest route over the mapped paths.

Navigation has a 3D front view and an aerial view, switched with one button. The switch also works on the lock screen. In 3D, the view turns with the phone's compass and names what is around you, with its height and distance. The map uses hill shading instead of contour lines. The 3D button opens the same view without a route.

While you follow a route, guidance keeps running with the screen off: it speaks, buzzes and shows the route on the lock screen.

The internet is used only for the weather: MET Norway's forecast for the summit and Dolgellau. The phone's location is never sent.

Pushing to this branch builds `CadairTrails.apk` and attaches it to a release.

Routes were traced from OpenStreetMap and have not been checked on the ground. Carry a paper map and compass.

Map data © OpenStreetMap contributors, SRTM. The map images in `app/src/main/assets/m` are adapted from OpenTopoMap and shared under CC-BY-SA 3.0. Lettering: DM Sans (SIL OFL, see `trail-font-licence.txt`). Heights from Terrain Tiles.
Weather from MET Norway (CC BY 4.0).

## Roads, paths and rights of way

Roads and paths are drawn live from line data, so they stay sharp at any zoom. Public footpaths, bridleways and byways follow the `designation` tag in OpenStreetMap (snapshot 27 December 2026, ODbL). Upper Fox's Path and the Stone Shoot are shown in red and are left out of the route planner.

## Maps for the rest of the UK

The Maps tab downloads a map of about 12 km across (4 to 6 km in cities) for any place in the UK and keeps it on the phone. `uk.js` turns the data into the same shape as the built-in map.

- Paths, roads, water, woods and places: OpenStreetMap (ODbL), one request per map through a public Overpass server, with two backups. Requests carry the app's own User-Agent. Please do not use this for bulk downloads.
- Heights: Terrain Tiles on AWS, zoom 12.
- Place search: Nominatim, only when Find is pressed.
- Scrambles, climbs, tidal paths and tagged hazards are drawn in red and left out of the route planner. Steep paths and paths beside cliffs carry a warning.
- Requests use a rounded map centre, not the phone's exact position. `MainActivity.HOSTS` lists every server a map may come from.

## 3.0

- Detailed drawing made on the phone: ground types, woodland, fields, walls, hedges, buildings, cliffs and finer hill shading.
- 48 map symbols (`icons.js`), names for woods, moors, streams and streets, and an information card for places and paths.
- Layers button, with optional contour lines and steep-ground shading.
- The built-in Cadair Idris map fetches its detail once, on first start with a signal. Its checked paths and blocked gullies stay as they were.
