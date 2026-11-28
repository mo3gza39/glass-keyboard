# Glass Keyboard

Personal Android keyboard (Arabic, English, French, Spanish, German).

- SwiftKey-measured layout with number row, long-press symbol strips and key preview
- Suggestions, touch-aware auto-correct (learns from typing), emoji by name
- On-device translation (Google ML Kit) that works in any app
- Clipboard history (7 days, pinning), incognito mode, customizable toolbar
- Themes: auto / light / dark / glass / liquid, iOS & Modern key sounds, custom emoji fonts

## Build

Requires JDK 17+ and the Android SDK (platform 35, build-tools 35).

```
echo "sdk.dir=/path/to/android-sdk" > local.properties
gradle assembleRelease
```

The APK is written to `app/build/outputs/apk/release/app-release.apk`.

Created by saeed & claude
