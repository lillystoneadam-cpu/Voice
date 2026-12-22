# Red Eye

A sleep recorder for a Samsung S22 on the bedside table. It listens with both microphones, separates snoring from talking, coughs, animal noises and bumps, learns who is who from the recordings you name, and gives each night a score with the reasons behind it.

It has no internet permission. Nights and recordings live in the app's private storage.

- `Engine.java` is the listening. Plain Java, tested by `tools/EngineTest.java`.
- `assets/logic.js` is the scoring and the reasons, tested by `tools/logic.test.js`.
- Every push runs both tests, builds `RedEye.apk` and attaches it to a GitHub release.

It does not measure sleep stages and it is not a medical device.
