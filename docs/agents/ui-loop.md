# Running and looking at the TV app without a device

The native TV app (`apps/tv-native`) runs on the JVM under Robolectric, at 1080p, with the real activity, real database and a
fake Xtream provider. A test can add a source, press keys on the remote and write a screenshot to `app/build/screenshots/`.
Read the PNGs to see what the viewer sees. No emulator or Stick is needed (there is no `/dev/kvm` in the cloud sandbox anyway).

```bash
cd apps/tv-native
gradle :app:testDebugUnitTest --tests '*FlowTest*'   # drive the app, screenshots in app/build/screenshots
gradle :core:heapLimitTest                           # a very large source imports and refreshes inside 192MB
gradle :core:test                                    # the vectors and the rest of core
```

Pieces (all in `app/src/test/kotlin/com/evcalex/testcard/tv/`):

- `FakeProvider` – an Xtream provider on a local socket, serving `packages/core/test-vectors/db/provider.json` (add `extraChannels`
  for a big list). `provider.requests` records every request, to count refreshes.
- `TestApp` – the app with in-memory logins (no Android Keystore off a device).
- `Screens` – `shoot` (window to PNG), `press` (remote keys), `settle` (let background work finish).
- `FlowTest` – the starting flow: launch, use without an account, add a source, browse.

Not covered, still needs the Stick: real video playback, true remote/D-pad feel and speed, the Stick's real memory.

## Setting up a fresh cloud sandbox

Needs JDK 17 (`apt-get install openjdk-17-jdk-headless`), the Android SDK (platform 36, build-tools 36.0.0, `sdk.dir` in
`apps/tv-native/local.properties`), and `ANDROID_HOME`. If Maven Central answers 429 (a shared address), point Gradle at Google's
mirror in `~/.gradle/init.d` and set `ROBOLECTRIC_REPO=https://maven-central.storage-download.googleapis.com/maven2` so Robolectric
fetches its Android jar from it. CI needs none of this.
