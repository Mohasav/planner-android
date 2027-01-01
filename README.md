# Taskly

**Your day. Your way.**

Taskly is an offline-first Android planner built with Kotlin, Jetpack Compose and Room. It combines tasks, goals, milestones, habits, reminders, completion history and a points/achievement system.

## Current release line

- Android app version: **2.1.0**
- Package: `com.mohasav.planner`
- Minimum Android: 9 (API 28)
- Cloud API: Flask + PostgreSQL (recommended for production) or SQLite for local development

## Product behaviour

- The local Room database remains the primary app experience. Tasks and goals remain usable without an account or internet connection.
- Signing in is optional. When signed in, tasks and goals sync in the background over HTTPS, with local pending changes, deletion tombstones and timestamp-based conflict handling.
- Habits, habit logs, reward transactions and achievements remain local in this release.
- ChatGPT integration uses a separate, user-created API key with explicit read and write scopes. Keys are hashed server-side and can be revoked in Taskly settings.

## Android build

The repository includes GitHub Actions workflows that install the Android SDK and build the APK. From an environment with Java 17, Android SDK 36 and Gradle 8.13:

```bash
gradle --no-daemon :app:assembleDebug
```

The debug APK is written to `app/build/outputs/apk/debug/`.

## Backend

See [`backend/README.md`](backend/README.md) for local setup, deployment configuration and API routes.

## ChatGPT connection

See [`docs/CHATGPT-INTEGRATION.md`](docs/CHATGPT-INTEGRATION.md). Create an integration key from **Taskly → Profile → Settings → Cloud & account → ChatGPT connection**. The API key is displayed only once.

## Security

Never commit `.env` files, database files, API keys, signing keystores or signing credentials. Use environment variables and your hosting provider's secret manager for production values.
