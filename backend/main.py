import asyncio
import base64
import hashlib
import hmac
import json
import os
import re
import time
from datetime import datetime, timedelta, timezone
from functools import lru_cache
from urllib.parse import urlencode, urlsplit

import httpx
from cryptography.hazmat.primitives import serialization
from cryptography.hazmat.primitives.asymmetric.ed25519 import Ed25519PrivateKey
from fastapi import FastAPI, Header, HTTPException, Query
import websockets

app = FastAPI(title="Pocket Option Signal Desk Backend", version="0.1.0")

ACCOUNT_ID = os.getenv("EXN_ACCOUNT_ID", "")
API_KEY = os.getenv("EXN_API_KEY", "")
PRIVATE_KEY_TEXT = os.getenv("EXN_PRIVATE_KEY", "")
DISCOVERY_URL = os.getenv("EXN_DISCOVERY_BASE_URL", "")
APP_ACCESS_TOKEN = os.getenv("APP_ACCESS_TOKEN", "")

def base_url(value: str) -> str:
    parsed = urlsplit(value)
    if (parsed.scheme != "https" or not parsed.hostname or parsed.username or parsed.password
            or parsed.path not in ("", "/") or parsed.query or parsed.fragment):
        raise ValueError("Expected an HTTPS base URL without credentials, path, query or fragment")
    return f"https://{parsed.netloc}"

@lru_cache(maxsize=1)
def signing_key() -> Ed25519PrivateKey:
    value = PRIVATE_KEY_TEXT.strip()
    if value.startswith("-----BEGIN PRIVATE KEY-----"):
        key = serialization.load_pem_private_key(value.encode(), password=None)
        if not isinstance(key, Ed25519PrivateKey):
            raise ValueError("Expected an Ed25519 private key")
        return key
    if not re.fullmatch(r"[0-9a-fA-F]{128}", value):
        raise ValueError("EXN_PRIVATE_KEY must be 128 hex characters or unencrypted PKCS#8 PEM")
    raw = bytes.fromhex(value)
    key = Ed25519PrivateKey.from_private_bytes(raw[:32])
    public = key.public_key().public_bytes(
        serialization.Encoding.Raw, serialization.PublicFormat.Raw
    )
    if public != raw[32:]:
        raise ValueError("Private key public half does not match its seed")
    return key

def b64url(raw: bytes) -> str:
    return base64.urlsafe_b64encode(raw).decode("ascii").rstrip("=")

def signed_get_headers(path_with_query: str) -> dict:
    timestamp = int(time.time() * 1000)
    payload = json.dumps({
        "api_key": API_KEY,
        "idempotency_key": "",
        "timestamp": timestamp,
        "sign_version": 1,
        "method": "GET",
        "path": path_with_query,
        "body_hash": b64url(hashlib.sha256(b"").digest()),
    }, separators=(",", ":"), ensure_ascii=False).encode("utf-8")
    return {
        "User-Agent": "PocketOptionSignalDesk/0.1",
        "EXN-API-KEY": API_KEY,
        "EXN-IDEMPOTENCY-KEY": "",
        "EXN-TIMESTAMP": str(timestamp),
        "EXN-SIGN-VERSION": "1",
        "EXN-DATA": b64url(payload),
        "EXN-SIGN": b64url(signing_key().sign(payload)),
    }

def require_app_access(token: str | None) -> None:
    if not APP_ACCESS_TOKEN:
        raise HTTPException(status_code=503, detail="Backend app access is not configured")
    if not token or not hmac.compare_digest(token, APP_ACCESS_TOKEN):
        raise HTTPException(status_code=401, detail="Unauthorized")

def exness_configured() -> bool:
    return bool(ACCOUNT_ID and API_KEY and PRIVATE_KEY_TEXT and DISCOVERY_URL)

async def exness_get(host: str, path: str) -> dict:
    try:
        async with httpx.AsyncClient(timeout=15.0, follow_redirects=False) as client:
            response = await client.get(
                host + path,
                headers=signed_get_headers(path),
            )
        if response.status_code != 200:
            # Do not return upstream headers, signed data, or credential material.
            raise HTTPException(status_code=502, detail=f"Exness request failed (HTTP {response.status_code})")
        return response.json()
    except HTTPException:
        raise
    except Exception:
        raise HTTPException(status_code=502, detail="Could not reach Exness API")


LIVE_INSTRUMENT = os.getenv("EXN_LIVE_INSTRUMENT", "EURUSD").strip().upper()
LIVE_TICK_MAX_AGE_SECONDS = 5
live_tick_state = {"status": "disabled", "instrument": LIVE_INSTRUMENT, "last_tick": None, "last_error": None}
live_tick_task: asyncio.Task | None = None

def signed_websocket_headers(path: str) -> dict:
    # Exness requires the WebSocket HTTP handshake to be signed as GET.
    return signed_get_headers(path)

async def live_ticks_worker() -> None:
    delay = 1
    while True:
        try:
            if not exness_configured():
                live_tick_state.update(status="disabled", last_error="Exness credentials are not configured")
                await asyncio.sleep(15)
                continue
            validate_account_id()
            access_point = await resolve_access_point()
            path = f"/v1/server-events/accounts/{ACCOUNT_ID}/ws/ticks"
            uri = access_point.replace("https://", "wss://", 1) + path
            headers = signed_websocket_headers(path)
            live_tick_state.update(status="connecting", last_error=None)
            async with websockets.connect(
                uri,
                additional_headers=headers,
                subprotocols=["exness-ws-protocol"],
                open_timeout=10,
                ping_interval=20,
                ping_timeout=20,
                max_size=1024 * 1024,
            ) as ws:
                await ws.send(json.dumps({
                    "id": "pocketdesk-live-ticks",
                    "subscribe": {
                        "event": "ticks",
                        "instruments": [LIVE_INSTRUMENT],
                        "send-last-ticks-on-subscribe": True,
                    },
                }))
                live_tick_state.update(status="connected", last_error=None)
                delay = 1
                async for raw in ws:
                    try:
                        message = json.loads(raw)
                    except (TypeError, ValueError):
                        continue
                    if not isinstance(message, dict):
                        continue
                    symbol = str(message.get("instrument", "")).upper()
                    try:
                        bid = float(message.get("bid"))
                        ask = float(message.get("ask"))
                    except (TypeError, ValueError):
                        continue
                    if symbol != LIVE_INSTRUMENT or not (0 < bid <= ask < float("inf")):
                        continue
                    received_at = datetime.now(timezone.utc)
                    live_tick_state.update(
                        status="connected",
                        last_tick={
                            "instrument": symbol,
                            "bid": bid,
                            "ask": ask,
                            "mid": (bid + ask) / 2,
                            "spread": ask - bid,
                            "timestamp": message.get("timestamp"),
                            "received_at": received_at.isoformat(),
                        },
                        last_error=None,
                    )
                live_tick_state.update(status="disconnected", last_error="Live price stream closed")
        except asyncio.CancelledError:
            raise
        except Exception:
            # Do not expose exception strings that could contain request metadata.
            live_tick_state.update(status="disconnected", last_error="Live price stream unavailable")
        await asyncio.sleep(delay)
        delay = min(delay * 2, 30)

@app.on_event("startup")
async def start_live_tick_worker():
    global live_tick_task
    live_tick_task = asyncio.create_task(live_ticks_worker())

@app.on_event("shutdown")
async def stop_live_tick_worker():
    if live_tick_task:
        live_tick_task.cancel()
        try:
            await live_tick_task
        except asyncio.CancelledError:
            pass


@app.get("/health")
async def health():
    return {"status": "ok", "service": "pocket-option-signal-desk-backend"}

@app.get("/ready")
async def ready():
    return {
        "service_ready": True,
        "exness_credentials_configured": exness_configured(),
        "app_access_configured": bool(APP_ACCESS_TOKEN),
        "trading_mode": "read-only",
        "orders_enabled": False,
    }

def validate_account_id() -> None:
    if not re.fullmatch(r"[1-9][0-9]*", ACCOUNT_ID) or int(ACCOUNT_ID) > 2**64 - 1:
        raise HTTPException(status_code=500, detail="Invalid configured account ID")


async def resolve_access_point() -> str:
    try:
        gateway = base_url(DISCOVERY_URL)
        signing_key()
    except Exception:
        raise HTTPException(status_code=500, detail="Backend Exness configuration is invalid")

    discovery_path = f"/v1/trading/access-point?account_id={ACCOUNT_ID}"
    discovery = await exness_get(gateway, discovery_path)
    access_point_value = discovery.get("access_point")
    try:
        access_point = base_url(access_point_value) if isinstance(access_point_value, str) else ""
    except Exception:
        access_point = ""
    if not access_point:
        raise HTTPException(status_code=502, detail="Exness host discovery returned no valid access point")
    return access_point


@app.get("/api/candles")
async def candles(
    instrument: str = Query(default="EURUSD", min_length=1, max_length=11),
    count: int = Query(default=30, ge=1, le=1000),
    x_app_token: str | None = Header(default=None),
):
    """Return genuine Exness one-minute bid candles, oldest first."""
    require_app_access(x_app_token)
    if not exness_configured():
        raise HTTPException(status_code=503, detail="Exness API credentials are not configured")
    validate_account_id()
    if not re.fullmatch(r"[A-Za-z0-9._-]{1,11}", instrument):
        raise HTTPException(status_code=400, detail="Invalid instrument symbol")

    access_point = await resolve_access_point()
    # Anchor at the current minute and use a negative count to request the
    # latest completed candles backwards in time. A positive count from a
    # recent timestamp returns only candles after that timestamp, which can
    # be empty while the market is closed.
    now = datetime.now(timezone.utc).replace(second=0, microsecond=0)
    from_time = now.isoformat().replace("+00:00", "Z")
    query = urlencode({
        "instrument": instrument,
        "timeframe": "M1",
        "price_type": "bid",
        "from": from_time,
        "count": -count,
    })
    candles_path = f"/v1/market-data/accounts/{ACCOUNT_ID}/candles?{query}"
    data = await exness_get(access_point, candles_path)
    values = data.get("candles")
    if not isinstance(values, list):
        raise HTTPException(status_code=502, detail="Exness returned an unexpected candle response")
    return {
        "instrument": instrument,
        "timeframe": "M1",
        "price_type": "bid",
        "candles": values,
        "count": len(values),
        "source": "Exness Trading API",
    }


@app.get("/api/account")
async def account(x_app_token: str | None = Header(default=None)):
    require_app_access(x_app_token)
    if not exness_configured():
        raise HTTPException(status_code=503, detail="Exness API credentials are not configured")
    validate_account_id()
    access_point = await resolve_access_point()
    account_path = f"/v1/configuration/accounts/{ACCOUNT_ID}/account"
    return await exness_get(access_point, account_path)

def validate_instrument(instrument: str) -> str:
    value = instrument.strip().upper()
    if not re.fullmatch(r"[A-Za-z0-9._-]{1,11}", value):
        raise HTTPException(status_code=400, detail="Invalid instrument symbol")
    return value



@app.get("/api/live-tick")
async def live_tick(
    instrument: str = Query(default="EURUSD", min_length=1, max_length=11),
    x_app_token: str | None = Header(default=None),
):
    """Return the latest cached live Exness tick; stale data is never marked live."""
    require_app_access(x_app_token)
    symbol = validate_instrument(instrument)
    if symbol != LIVE_INSTRUMENT:
        raise HTTPException(status_code=400, detail=f"Live stream is configured for {LIVE_INSTRUMENT}")
    tick = live_tick_state.get("last_tick")
    age_seconds = None
    fresh = False
    if tick:
        try:
            received = datetime.fromisoformat(tick["received_at"])
            age_seconds = max(0.0, (datetime.now(timezone.utc) - received).total_seconds())
            fresh = age_seconds <= LIVE_TICK_MAX_AGE_SECONDS
        except (KeyError, TypeError, ValueError):
            fresh = False
    return {
        "instrument": symbol,
        "status": "live" if fresh else live_tick_state["status"],
        "connected": live_tick_state["status"] == "connected",
        "fresh": fresh,
        "max_age_seconds": LIVE_TICK_MAX_AGE_SECONDS,
        "age_seconds": age_seconds,
        "tick": tick if fresh else None,
        "read_only": True,
    }


@app.get("/api/trading/snapshot")
async def trading_snapshot(x_app_token: str | None = Header(default=None)):
    """
    Read the current Exness trading snapshot: account state, open positions,
    and active orders. This endpoint is read-only and never submits orders.
    """
    require_app_access(x_app_token)
    if not exness_configured():
        raise HTTPException(status_code=503, detail="Exness API credentials are not configured")
    validate_account_id()
    access_point = await resolve_access_point()
    path = f"/v1/trading/accounts/{ACCOUNT_ID}/snapshot"
    snapshot = await exness_get(access_point, path)
    return {
        "account_id_configured": True,
        "snapshot": snapshot,
        "source": "Exness Trading API",
        "read_only": True,
    }


@app.get("/api/instrument-conditions")
async def instrument_conditions(
    instrument: str = Query(default="EURUSD", min_length=1, max_length=11),
    x_app_token: str | None = Header(default=None),
):
    """
    Read Exness instrument trading conditions for validation and risk sizing.
    No order is created or modified.
    """
    require_app_access(x_app_token)
    if not exness_configured():
        raise HTTPException(status_code=503, detail="Exness API credentials are not configured")
    validate_account_id()
    symbol = validate_instrument(instrument)
    access_point = await resolve_access_point()
    path = f"/v1/configuration/accounts/{ACCOUNT_ID}/instruments/{symbol}/conditions"
    conditions = await exness_get(access_point, path)
    return {
        "instrument": symbol,
        "conditions": conditions,
        "source": "Exness Trading API",
        "read_only": True,
    }
