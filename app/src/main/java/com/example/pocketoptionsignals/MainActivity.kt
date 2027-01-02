package com.example.pocketoptionsignals

import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.net.HttpURLConnection
import java.net.URL
import org.json.JSONObject

private const val BACKEND_BASE_URL = "https://pocketdesk-backend.onrender.com"

private fun backendGet(path: String, token: String, callback: (String) -> Unit) {
    Thread {
        val result = try {
            val connection = (URL(BACKEND_BASE_URL + path).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 20000
                readTimeout = 25000
                instanceFollowRedirects = false
                setRequestProperty("X-App-Token", token)
                setRequestProperty("Accept", "application/json")
            }
            try {
                val status = connection.responseCode
                val stream = if (status in 200..299) connection.inputStream else connection.errorStream
                val body = stream?.bufferedReader()?.use { it.readText() } ?: "No response body"
                "HTTP $status\\n$body"
            } finally {
                connection.disconnect()
            }
        } catch (error: Exception) {
            "Connection error: ${error.message ?: "Unable to reach PocketDesk backend"}"
        }
        Handler(Looper.getMainLooper()).post { callback(result) }
    }.start()
}

private data class CandleBar(val time: String, val open: Double, val high: Double, val low: Double, val close: Double)

private fun parseCandles(response: String): Pair<List<CandleBar>, String> {
    val body = response.substringAfter("\\n", "")
    if (!response.startsWith("HTTP 200") || body.isBlank()) return emptyList<CandleBar>() to "The backend did not return a successful candle response."
    return try {
        val root = JSONObject(body)
        val candles = root.optJSONArray("candles") ?: return emptyList<CandleBar>() to "The response did not contain a candles array."
        val parsed = mutableListOf<CandleBar>()
        fun number(obj: JSONObject?, key: String): Double? {
            if (obj == null || !obj.has(key) || obj.isNull(key)) return null
            val raw = obj.opt(key)
            val value = when (raw) { is Number -> raw.toDouble(); is String -> raw.trim().toDoubleOrNull() ?: Double.NaN; else -> Double.NaN }
            return value.takeIf { it.isFinite() && it > 0.0 }
        }
        for (i in 0 until candles.length()) {
            val c = candles.optJSONObject(i) ?: continue
            val bid = c.optJSONObject("bid"); val ask = c.optJSONObject("ask")
            val nested = bid ?: ask
            val o = number(c, "open") ?: number(c, "o") ?: number(nested, "open") ?: number(nested, "o")
            val h = number(c, "high") ?: number(c, "h") ?: number(nested, "high") ?: number(nested, "h")
            val l = number(c, "low") ?: number(c, "l") ?: number(nested, "low") ?: number(nested, "l")
            val cl = number(c, "close") ?: number(c, "c") ?: number(c, "close_price") ?: number(c, "closePrice") ?: number(c, "bid_close") ?: number(bid, "close") ?: number(bid, "c") ?: number(ask, "close") ?: number(ask, "c")
            if (o != null && h != null && l != null && cl != null && h >= maxOf(o, cl, l) && l <= minOf(o, cl, h)) {
                val time = c.optString("time", c.optString("timestamp", c.optString("open_time", "")))
                parsed.add(CandleBar(time, o, h, l, cl))
            }
        }
        parsed to if (parsed.isEmpty()) "Received ${candles.length()} records, but complete valid OHLC values were not recognised." else "Received ${parsed.size} complete OHLC candles, oldest to newest."
    } catch (e: Exception) { emptyList<CandleBar>() to "Could not read candle JSON: ${e.message ?: "invalid response"}" }
}

@Composable
private fun CandleChart(candles: List<CandleBar>) {
    if (candles.isEmpty()) return
    val low = candles.minOf { it.low }; val high = candles.maxOf { it.high }
    val span = (high - low).takeIf { it > 0.0 } ?: 0.00001
    Canvas(Modifier.fillMaxWidth().height(220.dp)) {
        val left = 8.dp.toPx(); val right = size.width - 8.dp.toPx()
        val top = 10.dp.toPx(); val bottom = size.height - 10.dp.toPx()
        val plotH = bottom - top; val step = (right - left) / candles.size
        repeat(5) { i -> val y = top + plotH * i / 4f; drawLine(Color.LightGray.copy(alpha = 0.45f), Offset(left, y), Offset(right, y), 1.dp.toPx()) }
        candles.forEachIndexed { i, c ->
            val x = left + step * (i + 0.5f)
            fun y(price: Double) = bottom - (((price - low) / span).toFloat() * plotH)
            val color = if (c.close >= c.open) Color(0xFF16A36A) else Color(0xFFE05252)
            drawLine(color, Offset(x, y(c.high)), Offset(x, y(c.low)), 1.4.dp.toPx())
            val oy = y(c.open); val cy = y(c.close); val bodyTop = minOf(oy, cy)
            val bodyHeight = maxOf(kotlin.math.abs(cy - oy), 2.dp.toPx())
            val width = maxOf(step * 0.62f, 2.dp.toPx())
            drawRect(color, Offset(x - width / 2f, bodyTop), Size(width, bodyHeight))
        }
        fun emaAt(index: Int, period: Int): Double? { if (index + 1 < period) return null; return ema(candles.take(index + 1).map { it.close }, period) }
        for (i in 1 until candles.size) {
            val x1 = left + step * (i - 0.5f); val x2 = left + step * (i + 0.5f)
            val fast1 = emaAt(i - 1, 9); val fast2 = emaAt(i, 9)
            if (fast1 != null && fast2 != null) drawLine(Color(0xFFFFB020), Offset(x1, bottom - (((fast1 - low) / span).toFloat() * plotH)), Offset(x2, bottom - (((fast2 - low) / span).toFloat() * plotH)), 2.dp.toPx())
            val slow1 = emaAt(i - 1, 21); val slow2 = emaAt(i, 21)
            if (slow1 != null && slow2 != null) drawLine(Color(0xFF4D8DFF), Offset(x1, bottom - (((slow1 - low) / span).toFloat() * plotH)), Offset(x2, bottom - (((slow2 - low) / span).toFloat() * plotH)), 2.dp.toPx())
        }
    }
}

@Composable
private fun RsiChart(candles: List<CandleBar>) {
    val values = candles.indices.map { index -> if (index < 14) null else rsi(candles.take(index + 1).map { it.close }, 14).takeIf { it.isFinite() } }
    Canvas(Modifier.fillMaxWidth().height(110.dp)) {
        val left = 8.dp.toPx(); val right = size.width - 8.dp.toPx()
        val top = 8.dp.toPx(); val bottom = size.height - 8.dp.toPx()
        fun y(value: Double) = bottom - (value.toFloat() / 100f) * (bottom - top)
        listOf(30.0, 50.0, 70.0).forEach { level -> val yy = y(level); drawLine(Color.LightGray.copy(alpha = 0.7f), Offset(left, yy), Offset(right, yy), 1.dp.toPx()) }
        val valid = values.mapIndexedNotNull { index, value -> value?.let { index to it } }
        for (i in 1 until valid.size) {
            val (ix1, v1) = valid[i - 1]; val (ix2, v2) = valid[i]
            val denom = (candles.size - 1).coerceAtLeast(1).toFloat()
            val x1 = left + (right - left) * (ix1 / denom); val x2 = left + (right - left) * (ix2 / denom)
            drawLine(Color(0xFFB56BDB), Offset(x1, y(v1)), Offset(x2, y(v2)), 2.dp.toPx())
        }
    }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MaterialTheme { SignalDeskV21() } }
    }
}

data class SignalRecord(
    val id: Long,
    val pair: String,
    val signal: String,
    val outcome: String = "PENDING"
)

private fun loadSignalRecords(context: Context): List<SignalRecord> {
    val raw = context.getSharedPreferences("signal_desk", Context.MODE_PRIVATE)
        .getString("history", "") ?: ""
    return raw.lineSequence().mapNotNull { line ->
        val parts = line.split("|")
        if (parts.size != 4) null else {
            val id = parts[0].toLongOrNull()
            if (id == null) null else SignalRecord(id, parts[1], parts[2], parts[3])
        }
    }.toList()
}

private fun saveSignalRecords(context: Context, records: List<SignalRecord>) {
    val raw = records.joinToString("\n") { "${it.id}|${it.pair}|${it.signal}|${it.outcome}" }
    context.getSharedPreferences("signal_desk", Context.MODE_PRIVATE)
        .edit().putString("history", raw).apply()
}

@Composable
fun SignalDeskV21() {
    val context = LocalContext.current
    var pair by remember { mutableStateOf("EUR/USD") }
    var closes by remember { mutableStateOf("") }
    var result by remember { mutableStateOf("WAIT") }
    var detail by remember { mutableStateOf("Enter 30 or more one-minute closing prices to test the analysis engine.") }
    var appToken by remember { mutableStateOf("") }
    var backendBusy by remember { mutableStateOf(false) }
    var liveTickEnabled by remember { mutableStateOf(false) }
    var liveTickDisplay by remember { mutableStateOf("No live price received yet.") }
    var liveTickStatus by remember { mutableStateOf("Live monitor stopped.") }
    var backendStatus by remember { mutableStateOf("Not tested") }
    var accountResponse by remember { mutableStateOf("") }
    var tradingSnapshotResponse by remember { mutableStateOf("") }
    var snapshotBusy by remember { mutableStateOf(false) }
    var plannedBalance by remember { mutableStateOf("100.00") }
    var riskPercent by remember { mutableStateOf("0.5") }
    var candleResponse by remember { mutableStateOf("") }
    var candleSummary by remember { mutableStateOf("No candle data loaded yet.") }
    var candleCount by remember { mutableIntStateOf(0) }
    var candleBars by remember { mutableStateOf<List<CandleBar>>(emptyList()) }
    var autoRefreshEnabled by remember { mutableStateOf(false) }
    var lastCandleRefresh by remember { mutableLongStateOf(0L) }
    var lastSuccessfulCandleRefresh by remember { mutableLongStateOf(0L) }
    var lastCandleError by remember { mutableStateOf("") }
    var candleDataStatus by remember { mutableStateOf("Waiting for the first successful candle fetch.") }
    var lastCandleSignature by remember { mutableStateOf("") }
    val records = remember { mutableStateListOf<SignalRecord>().apply { addAll(loadSignalRecords(context)) } }
    val canSave = result.startsWith("CALL candidate") || result.startsWith("PUT candidate")
    val wins = records.count { it.outcome == "WIN" }
    val losses = records.count { it.outcome == "LOSS" }
    val pending = records.count { it.outcome == "PENDING" }
    val settled = wins + losses
    val winRate = if (settled == 0) 0.0 else wins * 100.0 / settled

    val requestCandles: () -> Unit = {
        val instrument = pair.trim().uppercase(Locale.US).replace("/", "")
        if (instrument.isBlank()) {
            backendStatus = "Enter an Exness instrument symbol first"
        } else if (!backendBusy && appToken.isNotBlank()) {
            backendBusy = true
            backendStatus = "Downloading $instrument M1 candles…"
            candleResponse = ""
            lastCandleError = ""
            candleSummary = "Refresh in progress…"
            lastCandleRefresh = System.currentTimeMillis()
            backendGet("/api/candles?instrument=$instrument&count=30", appToken) { response ->
                backendBusy = false
                candleResponse = response
                val parsed = parseCandles(response)
                if (parsed.first.size >= 30) {
                    val newBars = parsed.first
                    val signature = newBars.joinToString("|") { "${it.time}:${it.open}:${it.high}:${it.low}:${it.close}" }
                    val changed = lastCandleSignature.isBlank() || signature != lastCandleSignature
                    candleBars = newBars
                    candleCount = newBars.size
                    candleSummary = parsed.second
                    lastSuccessfulCandleRefresh = System.currentTimeMillis()
                    lastCandleSignature = signature
                    candleDataStatus = if (changed) {
                        "New candle data received."
                    } else {
                        "No new candle data. The market may be closed or the data feed has not changed."
                    }
                    val closePrices = newBars.map { it.close }
                    closes = closePrices.joinToString(",") { String.format(Locale.US, "%.5f", it) }
                    val analysis = analyze(closePrices, instrument)
                    result = analysis.first
                    detail = analysis.second + "\\nSource: Exness M1 historical candles; refreshed automatically every 60 seconds when enabled."
                    backendStatus = "$instrument: ${newBars.size} candles loaded; signal calculated"
                    autoRefreshEnabled = true
                } else {
                    lastCandleError = if (response.startsWith("Connection error:")) {
                        response.substringAfter("Connection error:").trim()
                    } else if (response.startsWith("HTTP ")) {
                        response.substringBefore("\\n") + " — candle request failed"
                    } else {
                        parsed.second
                    }
                    candleDataStatus = "Refresh failed. Previous successful candle data, if any, is being kept."
                    candleSummary = if (candleBars.size >= 30) {
                        "Last successful data retained: ${candleBars.size} candles. Latest request failed."
                    } else {
                        parsed.second
                    }
                    backendStatus = "Candle refresh needs attention"
                    result = "WAIT"
                    detail = "Automatic analysis requires a successful response containing at least 30 valid Exness candles. $lastCandleError"
                }
            }
        }
    }

    LaunchedEffect(autoRefreshEnabled, appToken, pair, backendBusy) {
        if (autoRefreshEnabled && appToken.isNotBlank()) {
            while (true) {
                kotlinx.coroutines.delay(60_000)
                if (!backendBusy) requestCandles()
            }
        }
    }

    LaunchedEffect(liveTickEnabled, appToken, pair) {
        if (liveTickEnabled && appToken.isNotBlank()) {
            val instrument = pair.trim().uppercase(Locale.US).replace("/", "")
            liveTickStatus = "Connecting to the Exness live-price cache…"
            while (true) {
                backendGet("/api/live-tick?instrument=$instrument", appToken) { response ->
                    if (response.startsWith("HTTP 200")) {
                        try {
                            val root = JSONObject(response.substringAfter("\\n", ""))
                            val tick = root.optJSONObject("tick")
                            if (root.optBoolean("fresh", false) && tick != null) {
                                val bid = tick.optDouble("bid", Double.NaN)
                                val ask = tick.optDouble("ask", Double.NaN)
                                val spread = tick.optDouble("spread", Double.NaN)
                                if (bid.isFinite() && ask.isFinite() && spread.isFinite()) {
                                    liveTickDisplay = String.format(Locale.US, "BID %.5f  •  ASK %.5f  •  SPREAD %.5f", bid, ask, spread)
                                    liveTickStatus = "LIVE • Fresh within ${root.optInt("max_age_seconds", 5)} seconds"
                                } else {
                                    liveTickDisplay = "No valid price received."
                                    liveTickStatus = "Price response was invalid."
                                }
                            } else {
                                liveTickDisplay = "No fresh price available."
                                liveTickStatus = "Waiting for a new Exness tick • stale prices are hidden."
                            }
                        } catch (error: Exception) {
                            liveTickDisplay = "No live price available."
                            liveTickStatus = "Could not read the live-price response."
                        }
                    } else {
                        liveTickDisplay = "No live price available."
                        liveTickStatus = response.substringBefore("\\n").take(180)
                    }
                }
                kotlinx.coroutines.delay(2_000)
            }
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text("POCKET OPTION SIGNAL DESK", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        Text("Version 3.1", style = MaterialTheme.typography.headlineLarge)
        Text("Exness account dashboard • Intelligent risk planning • Demo-first testing")

        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("EXNESS CONNECTION", style = MaterialTheme.typography.titleMedium)
                Text("BACKEND: $backendStatus", color = MaterialTheme.colorScheme.primary)
                Text("ACCOUNT MODE: DEMO • READ-ONLY")
                Text("Use the secure backend connection below to test account details and retrieve historical EURUSD one-minute candles. No orders can be placed.")
            }
        }

        Card {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("EXNESS DEMO BACKEND TEST", style = MaterialTheme.typography.titleMedium)
                Text("Enter your app access token. It is kept only in this screen's memory and is not saved in the app or sent to GitHub.")
                OutlinedTextField(
                    value = appToken,
                    onValueChange = { appToken = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("PocketDesk app access token") },
                    visualTransformation = PasswordVisualTransformation()
                )
                Button(
                    onClick = {
                        backendBusy = true
                        backendStatus = "Testing account connection…"
                        accountResponse = ""
                        backendGet("/api/account", appToken) { response ->
                            backendBusy = false
                            accountResponse = response
                            backendStatus = if (response.startsWith("HTTP 200")) "Account request successful" else "Account request needs attention"
                        }
                    },
                    enabled = appToken.isNotBlank() && !backendBusy,
                    modifier = Modifier.fillMaxWidth()
                ) { Text(if (backendBusy) "PLEASE WAIT…" else "1. TEST EXNESS ACCOUNT DETAILS") }
                if (accountResponse.isNotBlank()) {
                    Text("ACCOUNT RESPONSE", style = MaterialTheme.typography.labelLarge)
                    Text(accountResponse.take(2500), style = MaterialTheme.typography.bodySmall)
                }
                OutlinedButton(
                    onClick = {
                        snapshotBusy = true
                        tradingSnapshotResponse = ""
                        backendGet("/api/trading/snapshot", appToken) { response ->
                            snapshotBusy = false
                            tradingSnapshotResponse = response
                        }
                    },
                    enabled = appToken.isNotBlank() && !snapshotBusy,
                    modifier = Modifier.fillMaxWidth()
                ) { Text(if (snapshotBusy) "LOADING ACCOUNT SNAPSHOT…" else "3. REFRESH BALANCE & POSITIONS") }
                if (tradingSnapshotResponse.isNotBlank()) {
                    Text("EXNESS ACCOUNT & POSITIONS SNAPSHOT", style = MaterialTheme.typography.labelLarge)
                    Text(tradingSnapshotResponse.take(6000), style = MaterialTheme.typography.bodySmall)
                    Text("Snapshot is read-only. If Exness is unavailable, refresh later; no orders are sent.", style = MaterialTheme.typography.bodySmall)
                }
                OutlinedButton(
                    onClick = { requestCandles() },
                    enabled = appToken.isNotBlank() && !backendBusy,
                    modifier = Modifier.fillMaxWidth()
                ) { Text("2. FETCH & ANALYZE 30 M1 CANDLES") }
                OutlinedButton(
                    onClick = { autoRefreshEnabled = !autoRefreshEnabled },
                    enabled = appToken.isNotBlank() && candleBars.size >= 30 && !backendBusy,
                    modifier = Modifier.fillMaxWidth()
                ) { Text(if (autoRefreshEnabled) "STOP AUTO REFRESH" else "START AUTO REFRESH") }
                Text(
                    if (lastCandleRefresh == 0L) "Last request: not yet attempted"
                    else "Last request attempt: " + SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(lastCandleRefresh)),
                    style = MaterialTheme.typography.bodySmall
                )
                Text(
                    if (lastSuccessfulCandleRefresh == 0L) "Last successful refresh: none yet"
                    else "Last successful refresh: " + SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(lastSuccessfulCandleRefresh)),
                    style = MaterialTheme.typography.bodySmall
                )
                Text(if (autoRefreshEnabled) "Auto refresh: ON • every 60 seconds" else "Auto refresh: OFF", style = MaterialTheme.typography.bodySmall)
                Text("CANDLES LOADED: $candleCount / 30", style = MaterialTheme.typography.titleSmall)
                Text(candleSummary, style = MaterialTheme.typography.bodySmall)
                Text("DATA CHANGE STATUS: $candleDataStatus", style = MaterialTheme.typography.bodySmall)
                if (lastCandleError.isNotBlank()) {
                    Text("LAST ERROR: $lastCandleError", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    Text("Check your internet connection and backend availability, then tap FETCH & ANALYZE to retry.", style = MaterialTheme.typography.bodySmall)
                }
                if (candleBars.isNotEmpty()) {
                    HorizontalDivider()
                    Text("EURUSD M1 CANDLE CHART", style = MaterialTheme.typography.titleSmall)
                    Text("Latest ${candleBars.size} historical OHLC candles • oldest to newest", style = MaterialTheme.typography.bodySmall)
                    Text("Candles • EMA 9 (amber) • EMA 21 (blue)", style = MaterialTheme.typography.bodySmall)
                    CandleChart(candleBars)
                    Text("RSI 14", style = MaterialTheme.typography.titleSmall)
                    RsiChart(candleBars)
                    val latest = candleBars.last()
                    Text(String.format(Locale.US, "Latest O: %.5f  H: %.5f  L: %.5f  C: %.5f", latest.open, latest.high, latest.low, latest.close), style = MaterialTheme.typography.bodySmall)
                }
                if (candleResponse.isNotBlank()) {
                    Text("CANDLE RESPONSE", style = MaterialTheme.typography.labelLarge)
                    Text(candleResponse.take(5000), style = MaterialTheme.typography.bodySmall)
                }
                Text("Read-only test only. Keep the token private. Do not share screenshots containing account details or the token.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        Card {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("LIVE EXNESS PRICE STREAM", style = MaterialTheme.typography.titleMedium)
                Text("Instrument: ${pair.trim().uppercase(Locale.US).replace("/", "")}", style = MaterialTheme.typography.bodySmall)
                Text(liveTickDisplay, style = MaterialTheme.typography.titleMedium)
                Text(liveTickStatus, style = MaterialTheme.typography.bodySmall, color = if (liveTickStatus.startsWith("LIVE")) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                Button(
                    onClick = {
                        liveTickEnabled = !liveTickEnabled
                        if (!liveTickEnabled) {
                            liveTickDisplay = "Live price monitor stopped."
                            liveTickStatus = "Live monitor stopped."
                        }
                    },
                    enabled = appToken.isNotBlank(),
                    modifier = Modifier.fillMaxWidth()
                ) { Text(if (liveTickEnabled) "STOP LIVE PRICE MONITOR" else "START LIVE PRICE MONITOR") }
                Text("The Android app checks the protected backend cache every 2 seconds. The backend only labels ticks live when they are no more than 5 seconds old. This monitor is read-only and cannot place trades.", style = MaterialTheme.typography.bodySmall)
            }
        }

        Text("Market", style = MaterialTheme.typography.titleMedium)
        OutlinedTextField(
            value = pair,
            onValueChange = { pair = it.uppercase(Locale.US).replace("|", "").take(20) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text("Instrument (example: EURUSD)") },
            supportingText = { Text("Use the exact instrument name available in your Exness account.") }
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AssistChip(onClick = { pair = "EURUSD" }, label = { Text("EURUSD") })
            AssistChip(onClick = { pair = "GBPUSD" }, label = { Text("GBPUSD") })
            AssistChip(onClick = { pair = "XAUUSD" }, label = { Text("XAUUSD") })
        }

        Card {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("SIGNAL ENGINE", style = MaterialTheme.typography.titleMedium)
                Text("1-minute • EMA 9 / EMA 21 • RSI 14")
                OutlinedTextField(
                    value = closes,
                    onValueChange = { closes = it },
                    modifier = Modifier.fillMaxWidth().height(150.dp),
                    label = { Text("Closing prices (oldest to newest)") },
                    placeholder = { Text("Automatic Exness candle loading is above. You can also paste 30+ prices manually.") }
                )
                Button(
                    onClick = {
                        val tokens = closes.split(",", "\n", ";").map { it.trim() }.filter { it.isNotEmpty() }
                        val parsed = tokens.mapNotNull { it.toDoubleOrNull() }
                        if (parsed.size != tokens.size || parsed.any { !it.isFinite() || it <= 0.0 }) {
                            result = "WAIT"
                            detail = "Enter valid positive prices only. Separate each price with a comma or new line."
                        } else {
                            val analysis = analyze(parsed, pair)
                            result = analysis.first
                            detail = analysis.second
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("ANALYZE PRICES") }
                HorizontalDivider()
                Text("LATEST ANALYSIS", style = MaterialTheme.typography.labelLarge)
                Text(result, style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.primary)
                Text(detail)
                Button(
                    onClick = {
                        val record = SignalRecord(System.currentTimeMillis(), pair, result)
                        records.add(0, record)
                        saveSignalRecords(context, records)
                    },
                    enabled = canSave,
                    modifier = Modifier.fillMaxWidth()
                ) { Text("SAVE SIGNAL TO JOURNAL") }
                Text(
                    "Only CALL and PUT candidates can be saved. WAIT results are not trade entries.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        Card {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("DEMO PERFORMANCE JOURNAL", style = MaterialTheme.typography.titleMedium)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Column { Text("Wins"); Text("$wins", style = MaterialTheme.typography.headlineSmall) }
                    Column { Text("Losses"); Text("$losses", style = MaterialTheme.typography.headlineSmall) }
                    Column { Text("Pending"); Text("$pending", style = MaterialTheme.typography.headlineSmall) }
                }
                Text("Settled outcomes: $settled")
                Text("Recorded win rate: ${String.format(Locale.US, "%.1f", winRate)}%")
                Text("This is a record of your manually marked results, not a prediction of future performance.")
                HorizontalDivider()
                if (records.isEmpty()) {
                    Text("No saved signals yet. Analyse a price sample and save a CALL or PUT candidate.")
                } else {
                    records.take(30).forEach { record ->
                        Column(
                            Modifier.fillMaxWidth().padding(vertical = 5.dp),
                            verticalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            val stamp = SimpleDateFormat("dd MMM, HH:mm", Locale.getDefault()).format(Date(record.id))
                            Text("${record.pair} • ${record.signal}", style = MaterialTheme.typography.titleSmall)
                            Text("$stamp • Outcome: ${record.outcome}")
                            if (record.outcome == "PENDING") {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedButton(onClick = {
                                        val index = records.indexOfFirst { it.id == record.id }
                                        if (index >= 0) {
                                            records[index] = records[index].copy(outcome = "WIN")
                                            saveSignalRecords(context, records)
                                        }
                                    }) { Text("Mark WIN") }
                                    OutlinedButton(onClick = {
                                        val index = records.indexOfFirst { it.id == record.id }
                                        if (index >= 0) {
                                            records[index] = records[index].copy(outcome = "LOSS")
                                            saveSignalRecords(context, records)
                                        }
                                    }) { Text("Mark LOSS") }
                                }
                            }
                            HorizontalDivider()
                        }
                    }
                    if (records.size > 30) {
                        Text("Showing the latest 30 of ${records.size} saved signals.")
                    }
                }
            }
        }

        Card {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("INTELLIGENT RISK PLANNER — DEMO", style = MaterialTheme.typography.titleMedium)
                Text("Enter the account balance shown by Exness. This planner estimates a risk budget; it does not calculate a broker-valid lot size or place orders.")
                OutlinedTextField(
                    value = plannedBalance,
                    onValueChange = { plannedBalance = it.filter { ch -> ch.isDigit() || ch == '.' }.take(12) },
                    modifier = Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text("Account balance (account currency)") }
                )
                OutlinedTextField(
                    value = riskPercent,
                    onValueChange = { riskPercent = it.filter { ch -> ch.isDigit() || ch == '.' }.take(5) },
                    modifier = Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text("Risk budget per trade (%)") }
                )
                val balanceValue = plannedBalance.toDoubleOrNull()
                val percentValue = riskPercent.toDoubleOrNull()
                val validPlan = balanceValue != null && balanceValue > 0.0 && percentValue != null && percentValue in 0.1..1.0
                Text(if (validPlan) String.format(Locale.US, "Planned maximum loss budget: %.2f (%.2f%%)", balanceValue!! * percentValue!! / 100.0, percentValue) else "Enter a positive balance and risk between 0.1% and 1.0%.")
                Text("Conservative guardrails: maximum 2 simultaneous positions; pause after 2 consecutive losses; no martingale.")
                Text("This is a planning estimate only. Actual volume must use Exness contract size, tick value, margin and stop-distance rules before any future order feature.", style = MaterialTheme.typography.bodySmall)
            }
        }

        Card {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("NEXT DEVELOPMENT STAGE", style = MaterialTheme.typography.titleMedium)
                Text("Push notifications and automatic demo order execution are not included in Version 3.1. They require separate implementation, broker permission checks, instrument-specific sizing validation and controlled demo testing.")
                Text("Never paste your Exness password, API secret, or private signing key into this app or GitHub.")
            }
        }

        Text(
            "Safety: EMA/RSI signals are experimental and unvalidated. A signal is not a prediction or guarantee. This version does not place trades.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

fun ema(values: List<Double>, period: Int): Double {
    if (values.size < period) return Double.NaN
    val multiplier = 2.0 / (period + 1)
    var average = values.take(period).average()
    for (value in values.drop(period)) {
        average = value * multiplier + average * (1.0 - multiplier)
    }
    return average
}

fun rsi(values: List<Double>, period: Int = 14): Double {
    if (period <= 0 || values.size <= period) return Double.NaN
    if (values.any { !it.isFinite() || it <= 0.0 }) return Double.NaN

    // Wilder's RSI: losses are stored as positive magnitudes, never negative sums.
    val changes = values.zipWithNext { previous, current -> current - previous }
    var averageGain = changes.take(period).sumOf { change -> maxOf(change, 0.0) } / period
    var averageLoss = changes.take(period).sumOf { change -> maxOf(-change, 0.0) } / period

    for (change in changes.drop(period)) {
        val gain = maxOf(change, 0.0)
        val loss = maxOf(-change, 0.0)
        averageGain = ((averageGain * (period - 1)) + gain) / period
        averageLoss = ((averageLoss * (period - 1)) + loss) / period
    }

    if (averageLoss == 0.0) return if (averageGain == 0.0) 50.0 else 100.0
    if (averageGain == 0.0) return 0.0

    val relativeStrength = averageGain / averageLoss
    return (100.0 - (100.0 / (1.0 + relativeStrength))).coerceIn(0.0, 100.0)
}

fun analyze(values: List<Double>, pair: String = "Unknown"): Pair<String, String> {
    if (values.size < 30) return "WAIT" to "Not enough data: provide at least 30 valid closing prices."
    if (values.any { !it.isFinite() || it <= 0.0 }) {
        return "WAIT" to "Invalid price data: all closing prices must be finite positive numbers, ordered oldest to newest."
    }

    val fast = ema(values, 9)
    val slow = ema(values, 21)
    val momentum = rsi(values, 14)
    if (!fast.isFinite() || !slow.isFinite() || !momentum.isFinite() || momentum !in 0.0..100.0) {
        return "WAIT" to "Indicator calculation is invalid. Check the candle data before analysing."
    }

    val last = values.last()
    val bullishTrend = fast > slow
    val bearishTrend = fast < slow
    val priceAboveAverages = last > fast && last > slow
    val priceBelowAverages = last < fast && last < slow
    val bullishMomentum = momentum in 55.0..68.0
    val bearishMomentum = momentum in 32.0..45.0

    // A candidate is shown only when trend, price position, and RSI all agree.
    val callChecks = listOf(bullishTrend, priceAboveAverages, bullishMomentum).count { it }
    val putChecks = listOf(bearishTrend, priceBelowAverages, bearishMomentum).count { it }
    val signal = when {
        callChecks == 3 -> "CALL candidate — confirmed"
        putChecks == 3 -> "PUT candidate — confirmed"
        else -> "WAIT — confirmation incomplete"
    }
    val trendText = when {
        bullishTrend -> "Bullish (EMA 9 above EMA 21)"
        bearishTrend -> "Bearish (EMA 9 below EMA 21)"
        else -> "Neutral (EMAs equal)"
    }
    val priceText = when {
        priceAboveAverages -> "Confirmed above both EMAs"
        priceBelowAverages -> "Confirmed below both EMAs"
        else -> "Not beyond both EMAs"
    }
    val momentumText = when {
        bullishMomentum -> "Bullish RSI zone (55–68)"
        bearishMomentum -> "Bearish RSI zone (32–45)"
        else -> "RSI outside confirmation zones"
    }
    val strength = maxOf(callChecks, putChecks)
    val explanation = String.format(
        Locale.US,
        "Pair: %s • Closes: %d • Last: %.5f\\nEMA 9: %.5f • EMA 21: %.5f • RSI 14: %.1f\\nSignal confirmation: %d/3\\nTrend: %s\\nPrice position: %s\\nMomentum: %s\\nA CALL/PUT candidate requires all 3 checks to agree. Otherwise the engine returns WAIT. This experimental filter is not validated for profitability.",
        pair, values.size, last, fast, slow, momentum, strength, trendText, priceText, momentumText
    )
    return signal to explanation
}
