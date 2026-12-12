# OBus Installer

Patch-only ONAY/OBus mod installer for Android.

OBus is being built as a Vanced Manager-style local patcher. It does **not** distribute ONAY itself. The public repository and GitHub releases contain only:

- the installer/updater application (`com.kotekompotek.obus.installer`);
- the patch rules (`patch.json`);
- the small OBus payload dex that is added locally;
- source code for the patcher, payload, and installer.

No original ONAY APKs, split APKs, decompiled ONAY code, extracted secrets, account tokens, keystores, or patched APKs are committed or released.

## Requirements

- official ONAY installed on the device;
- Android 8.0+ for the installer in the current apkzlib/apksig-based implementation;
- a supported ONAY version, currently 3.6.5 / versionCode 23310;
- permission to install unknown apps for the installer.

## How it works

On the user's device the installer:

1. locates the installed official ONAY application (`kz.onay`);
2. verifies that its version is listed as supported in the patch metadata;
3. reads the already installed base and split APKs through `ApplicationInfo.sourceDir` / `splitSourceDirs`;
4. patches their binary Android manifests:
   - package name becomes `com.kotekompotek.obus`;
   - provider authorities are renamed to the new package;
   - the existing androidx-startup initializer entry is redirected to `com.kotekompotek.obus.ObusInitializer`;
5. inserts the OBus payload as the next `classesN.dex` in the base APK;
6. preserves split structure and uncompressed/page-aligned native libraries;
7. signs all patched APKs with a device-local randomly generated key;
8. installs the base and all splits in one `PackageInstaller` session.

The generated mod key never leaves installer-private storage. It is reused for subsequent mod updates on that device. If installer data is erased, Android can no longer update the existing mod in-place because its signing certificate no longer matches; the mod then has to be reinstalled.

The installer/updater APK itself is signed centrally with the normal GitHub release key. The mod APKs are **not** centrally signed or distributed.

## Current payload behavior

The initial payload is intentionally small and defensive:

- starts from the stock androidx-startup `InitializationProvider` before `Application.onCreate()`;
- confines itself to the main app process;
- starts a tiny local HTTP API used by the OBus/2GIS integration;
- monitors the host app's own `OnayApp.get().getAccountManager()` reflectively once Dagger initialization is complete;
- exposes only non-secret account presence/status in `/health`, never raw tokens;
- currently uses the unauthenticated public Oskemenbus API as the primary live-position provider;
- catches failures so the host ONAY application must not crash because of the mod.

## Repository modules

- `installer/` — user-facing installer/updater app;
- `patcher/` — pure Java binary-XML/APK/signature patching engine;
- `payload/` — code compiled into the dex inserted into ONAY;
- `app/` — original standalone proxy prototype kept only as legacy reference; it is not part of the release workflow.

## Build

Use a JDK supported by Gradle 8.9, for example JDK 17 or 21:

```bash
JAVA_HOME=/path/to/jdk-21 ./gradlew :installer:assembleDebug :installer:packagePatchBundle
```

Outputs:

- `installer/build/outputs/apk/debug/installer-debug.apk`
- `build/dist/obus-patch.zip`

The patch zip is a public artifact and contains only `patch.json` plus the OBus `payload.dex`.

## Release/updates

`.github/workflows/release.yml` builds:

- `obus-installer.apk` — centrally signed installer/updater;
- `obus-patch.zip` — unsigned patch metadata and payload bundle.

The installer first tries the latest `obus-patch.zip` from GitHub Releases and falls back to its bundled copy. Android still shows normal installation confirmations; no update is installed silently.

## Security and legal boundaries

- Do not commit ONAY APKs or patched outputs.
- Do not commit decompiled ONAY source or extracted proprietary resources.
- Do not commit account tokens, secure-preference keys, signing keys, or credentials.
- `D:\Code\onay-re-private` is a local private reverse-engineering/test workspace and must not be published wholesale.
- Patch metadata contains version constraints so an unknown ONAY update fails closed instead of producing an untested mod.

## Known MVP limitations

- End-to-end installation/runtime still needs validation on a physical device for every new ONAY target.
- The current binary-XML patcher rewrites the shared string pool but cannot yet add arbitrary new manifest components such as a new VPN service or UI activity.
- The first payload focuses on initializer startup, account introspection, and the local position API. VPN capture and richer UI are intentionally deferred.
- Google/Firebase/Maps functionality may depend on package name or signing certificate and must be observed separately in the patched app.
- Remote patch bundles currently trust the GitHub release channel; cryptographic patch-bundle signing is a planned hardening step.
