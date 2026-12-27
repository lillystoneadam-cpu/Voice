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
