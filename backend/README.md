# Pocket Option Signal Desk backend

A small, read-only FastAPI service intended for deployment to Render or Google Cloud Run.

## Current scope

- `GET /health`: public liveness check.
- `GET /ready`: reports whether server-side configuration exists (does not expose values).
- `GET /api/account`: protected read-only account lookup using the Exness Trading API.
- `GET /api/candles?instrument=EURUSD&count=30`: protected retrieval of genuine Exness M1 bid candles, returned oldest first.
- `GET /api/trading/snapshot`: protected, read-only account state, open positions, and active orders snapshot.
- `GET /api/instrument-conditions?instrument=EURUSD`: protected, read-only instrument trading conditions for future risk validation.
- No order, position-modification, transfer, or withdrawal endpoints exist.
- Live tick WebSocket streaming and Android integration are a later step; this endpoint retrieves completed historical candles, not a continuous live tick stream.

## Required server-side environment variables

Set these in the Cloud Run service configuration / Secret Manager. Never commit them to Git or put them in the APK.

- `EXN_API_KEY`: public API key identifier from Exness.
- `EXN_PRIVATE_KEY`: Exness-generated Ed25519 private signing key (128 hex characters) or unencrypted PKCS#8 PEM.
- `EXN_ACCOUNT_ID`: selected Exness demo account ID.
- `EXN_DISCOVERY_BASE_URL`: exact Trading API Gateway HTTPS hostname shown in the Exness API Management DNS widget.
- `APP_ACCESS_TOKEN`: separate random token to protect the prototype app endpoint. For a production mobile release, replace this shared-token approach with Firebase Authentication or another user identity system; a token embedded in an APK can be extracted.

## Deploy to Google Cloud Run

1. Create/select a Google Cloud project and enable billing, Cloud Run, and Artifact Registry.
2. Create secrets in Secret Manager for the five values above. Do not put secret values in GitHub Actions or source files.
3. Deploy the `backend/` directory as a Cloud Run service from source or build its Dockerfile.
4. Attach the secrets as environment variables using Cloud Run's Secret Manager integration.
5. Require HTTPS; keep the service unauthenticated only if the app-token check is enabled and configured. Prefer Firebase Authentication before wider use.
6. Visit `/health`, then `/ready`. Only after server-side secrets are configured should the protected `/api/account` endpoint be tested.

## Important

- This is a read-only prototype. The API key should have Trading Read-only scope and only the demo account selected.
- Exness host discovery is performed for the selected account; do not hardcode or guess an access-point hostname.
- The service does not log credentials or signed headers.
- Do not set Exness Allowed IPs until the Cloud Run outbound static IP is deliberately configured and verified.
- No trading endpoint is implemented. Do not upgrade the key to Full access for this prototype.
