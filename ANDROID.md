# Android app

Native Android application built with Kotlin and Jetpack Compose.

## Build

GitHub Actions workflow `Android APK` builds a debug APK on Android-source changes and can also be started manually. The APK is published as the `berezhny-dialog-debug-apk` artifact.

## MVP

- Two participant profiles in one local conversation.
- Message history stored in app-private preferences on the device.
- Local wording suggestions and tone-marker hints.
- No account, server, analytics, or API key required.

The wording helper and tone check are simple heuristics, not psychological assessment. Cloud synchronization and optional AI integration are future tasks.
