# Contributing to Melodix

Bug reports (with a diagnostic report from Settings), fixes and translations are welcome. Open issues at https://github.com/Souxch06/Melodix/issues — include the app version, Android version, device model, reproduction steps, expected behavior, and useful logs or screenshots.

## Build and test

Requirements: JDK 17+ and the Android SDK (compileSdk 37). The Android project is in `base/`.

```bash
cd base
./gradlew assembleDebug
./gradlew :app:testDebugUnitTest :api-spotify:test :api-ytmusic:test :api-web:test
```

Put your SDK path in `base/local.properties` (`sdk.dir=...`). The live API tests (`:host-cdp:test`) need a desktop Chrome signed in to the Web Player; see the README.

The YTM page bridge has synthetic Node-based tests in `:api-ytmusic:test`; install Node.js to run them rather than skip them. YTM parser and pagination tests use fixtures without an account. When changing shared WebView or playback code, check both account paths. Provider-specific rows and continuation tokens must not include unrelated recommendation shelves.

## Changes

- Keep a change focused, and write it like the code around it. Texts in the repository (code, comments, strings in `values/`, docs) are in English; translations go in the matching `values-xx/` folder.
- Add or update a unit test when you fix a bug or change a rule.
- Commit messages are one plain sentence in English that says what changes for the user (or what was wrong), not a list of files.

## License

Contributions to Melodix are released under GPL-3.0. If you reuse this code, keep the notices (see THIRD_PARTY_NOTICES.md) and publish your complete source under GPL-3.0.
