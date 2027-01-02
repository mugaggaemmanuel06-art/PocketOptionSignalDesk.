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

## Exness backend (Version 2.6 / Version 3.0 foundation)

The FastAPI backend can be configured with Exness Trading API credentials stored as Render environment variables. Keep the private signing key and API key on the server; never put them in Android source code or commit them to GitHub.

Protected endpoints use the `X-App-Token` request header:

- `GET /api/account` — account configuration details.
- `GET /api/candles?instrument=EURUSD&count=30` — historical M1 bid candles.
- `GET /api/trading/snapshot` — current account trading snapshot, including open positions and active orders.
- `GET /api/instrument-conditions?instrument=EURUSD` — instrument volume, precision and trading constraints.

The two Version 3 foundation endpoints are read-only. They do not place, modify, or close orders. `/ready` continues to report `trading_mode=read-only` and `orders_enabled=false` until a separately reviewed trading implementation is completed and explicitly enabled.

### Version 3 implementation sequence

1. Confirm snapshot and instrument-condition responses against the connected Exness account.
2. Add authenticated live tick and transaction-event streaming with reconnect and snapshot reconciliation.
3. Add selectable DEMO and REAL account profiles with separate server-side credentials/account IDs.
4. Add risk validation, manual order workflow, execution confirmation, and emergency stop.
5. Add automatic strategy execution only after the preceding controls are tested.

Real-account execution must remain disabled by default. An API acknowledgement is not proof of execution; the backend must reconcile the final Exness transaction event and current snapshot.
