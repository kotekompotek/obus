# OBus

Android proxy that supplies ONAY bus routes and live vehicle positions to a locally patched 2GIS client.

## Security model

This repository intentionally contains **no ONAY tokens, account credentials, keystores, pulled APKs, or reverse-engineering artifacts**.

At runtime OBus:

1. Locates the installed official ONAY application (`kz.onay`) through Android package visibility.
2. Reads the token support library directly from that installed APK and extracts only the application-level credential needed to call the ONAY account API.
3. Uses the user's own ONAY phone number/password once to obtain an account transport token.
4. Stores the resulting transport token locally and stores the password encrypted with Android Keystore solely so the transport token can be refreshed after server-side expiry.
5. Does not upload credentials or tokens anywhere except the official ONAY API endpoints.

Token values are never written to source code or logs.

## Build

```bash
./gradlew assembleDebug
```

Release builds are produced by `.github/workflows/release.yml` when a `v*` tag is pushed. The signing key is supplied only through GitHub Actions secrets and is never committed.

## OTA updates

The app checks the latest GitHub Release in `kotekompotek/obus`. Android still shows the normal package-install confirmation; OBus cannot and does not install updates silently.

For best compatibility use release tags in the form `v<versionName>+<versionCode>`, for example `v1.1+2`.
