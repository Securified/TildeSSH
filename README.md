<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/images/readme-logo-dark.svg">
    <img src="docs/images/readme-logo-light.svg" alt="Carrot SSH" width="420">
  </picture>
</p>

A small SSH client for Android with tabs, snippets and a full-color terminal.

- Saved hosts in groups with search and sorting.
- Sessions stay open in tabs in the background.
- Login with an SSH key, a password or both; keys can be generated or imported.
- A terminal key row for Esc, Tab, Ctrl, Alt and arrows, plus snippets.
- Follows wallpaper colors and light or dark mode (Material You).
- No accounts, telemetry or ads.

Requires Android 16 or newer.

## Screenshots

Home, with dynamic color off and on:

| Off | On |
|---|---|
| ![Home with dynamic color off](docs/screenshots/dynamic-color-off.png) | ![Home with dynamic color on](docs/screenshots/dynamic-color-on.png) |

| Terminal | Vim | Settings |
|---|---|---|
| ![Terminal with a session menu](docs/screenshots/terminal.png) | ![Editing a file in vim](docs/screenshots/vim.png) | ![Settings](docs/screenshots/settings.png) |

## Permissions

- Internet: connects to your SSH servers.
- Foreground service and notifications: keeps sessions open in the background.
- Biometrics: optional App lock.
- Overlay control: hides other apps over host-key and paste prompts.

No storage, contacts, location, camera or microphone access. Key files are
imported through the system file picker.

## Security

- Passwords and keys are encrypted with a device-bound Android Keystore key
  that only works while the phone is unlocked.
- Server keys are shown on first connection and pinned per host and port; a
  changed key gets a warning.
- Ed25519, ECDSA and rsa-sha2 keys, Curve25519 or ECDH key exchange, and
  post-quantum key exchange (ML-KEM or Sntrup761 hybrids) when the server
  supports it. SHA-1, CBC and DSA are never negotiated.
- Optional App lock, screenshot blocking, and no backups.

## Build

Requires JDK 17 and the Android SDK (platform 37.2).

```bash
./gradlew assembleDebug        # debug APK
./gradlew testDebugUnitTest    # unit tests
./gradlew lintDebug            # strict lint
./gradlew assembleStaging      # release config signed with the debug key, for device testing
```

Release APK signing certificate (SHA-256), for verifying downloads:
`1542b7a3ae9077e71b098ec70d89f4e848d8c9b9ca277c0c130c1611adf1da4c`

## License

Copyright (C) 2026 Carrot SSH contributors

Carrot SSH is free software: you can redistribute it and/or modify it under the terms
of the [GNU General Public License](LICENSE), version 3 only (SPDX
`GPL-3.0-only`). It comes with ABSOLUTELY NO WARRANTY. The third-party notices
are in the app under Settings > About and in
[`third_party_licenses.txt`](app/src/main/res/raw/third_party_licenses.txt).
