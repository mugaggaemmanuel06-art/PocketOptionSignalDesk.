# Pocket Option Signal Desk (starter APK project)

A signal-only Android starter app configured for forex, 1-minute analysis, and a $100 demo balance.

## What it does
- Accepts 1-minute closing prices pasted oldest-to-newest.
- Calculates EMA(9), EMA(21), and RSI(14).
- Displays a CALL candidate, PUT candidate, or WAIT.
- Includes conservative demo risk reminders.

## Critical limitations
- No live market data feed is included.
- No Pocket Option account/API connection is included.
- It does not execute trades or send push notifications.
- The EMA/RSI rule is an experimental baseline, not a proven profitable strategy.
- Do not use real money based on these signals.

## Build the APK using GitHub Actions
1. Create a new empty GitHub repository.
2. Upload the contents of this ZIP to the repository (keep folder structure).
3. Open the repository's **Actions** tab and allow workflows if prompted.
4. Select **Build Android APK**, then **Run workflow**.
5. When it finishes, open the completed run and download the `PocketOptionSignalDesk-debug-apk` artifact.
6. Extract the downloaded ZIP; install `app-debug.apk` on Android. You may need to allow installation from that browser/file manager.

The workflow builds a debug APK. Android may show an install warning because it is not Play Store signed. Only install builds from your own repository.

## Project
- Package: `com.example.pocketoptionsignals`
- Version: `0.1`
- Minimum Android: 6.0 (API 23)
