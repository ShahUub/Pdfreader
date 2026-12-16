# Contributing

Bug reports and ideas are welcome. Please open an issue first for larger changes.

## Build locally
1. Install Android Studio (or JDK 17 and the Android SDK, platform 35).
2. Run `./gradlew :app:assembleDebug`. The APK is written to `app/build/outputs/apk/debug/`.

## Guidelines
- Keep the app free of third-party runtime dependencies unless there is a strong reason.
- Annotations are stored in PDF page units, so they stay in place at any zoom. Keep it that way.
- Describe what you changed and how you tested it in the pull request.
