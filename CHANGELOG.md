# Changelog

## 2.1.0

- Refined the Deep Ocean interface across the dashboard, tasks, goals, profile, history, settings and rewards.
- Added optional account sign-in and registration without making offline use dependent on an account.
- Added Android Keystore-backed encrypted session-token storage.
- Added WorkManager background sync for tasks and goals, including immediate sync after local task/goal changes and periodic retry when connectivity returns.
- Added stable client IDs, soft-delete tombstones and timestamp conflict protection for cross-device task/goal sync.
- Added ChatGPT integration-key creation, one-time key display, clipboard copy, key listing and revocation in Taskly settings.
- Added scoped ChatGPT task/goal read, create, update and delete endpoints, OpenAPI schema and integration audit history.
- Corrected the Android auth user ID type to match the backend UUID string.
- Updated GitHub Actions to run backend tests and build the Android app; release APK names now follow the pushed version tag.

### Verification

- Backend tests: 7 passing.
- Backend Python syntax: passing.
- Workflow and Render YAML parsing: passing.
- Android APK build: not run in this workspace because an Android SDK/Gradle installation is unavailable. GitHub Actions is configured to perform the Android build after push.
