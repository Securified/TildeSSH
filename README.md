# Tilde SSH

A small, private SSH client for Android with tabs, snippets and a full-color terminal.

Requires Android 16 or newer.

## Screenshots

Home, with dynamic color off and on:

| Off | On |
|---|---|
| ![Home with dynamic color off](docs/screenshots/dynamic-color-off.png) | ![Home with dynamic color on](docs/screenshots/dynamic-color-on.png) |

| Terminal | Vim | Settings |
|---|---|---|
| ![Terminal with a session menu](docs/screenshots/terminal.png) | ![Editing a file in vim](docs/screenshots/vim.png) | ![Settings](docs/screenshots/settings.png) |

## Build

Requires JDK 17 and the Android SDK (platform 37.2).

```bash
./gradlew assembleDebug        # debug APK
./gradlew testDebugUnitTest    # unit tests
./gradlew lintDebug            # strict lint
./gradlew assembleStaging      # R8 build signed with the debug key
```

## License

Copyright (C) 2026 Tilde SSH contributors

GNU GPL, version 3 only (`GPL-3.0-only`), with ABSOLUTELY NO WARRANTY.
See [LICENSE](LICENSE); third-party notices are in
[`third_party_licenses.txt`](app/src/main/res/raw/third_party_licenses.txt).
