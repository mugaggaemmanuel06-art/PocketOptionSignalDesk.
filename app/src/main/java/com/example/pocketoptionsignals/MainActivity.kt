package com.example.pocketoptionsignals

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.util.Locale

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MaterialTheme { SignalDeskV2() } }
    }
}

@Composable
fun SignalDeskV2() {
    var pair by remember { mutableStateOf("EUR/USD") }
    var closes by remember { mutableStateOf("") }
    var result by remember { mutableStateOf("WAIT") }
    var detail by remember { mutableStateOf("Enter 30 or more one-minute closing prices to test the analysis engine.") }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text("POCKET OPTION SIGNAL DESK", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        Text("Version 2.0", style = MaterialTheme.typography.headlineLarge)
        Text("Market monitor • Signal analysis • Demo-first development")

        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("EXNESS CONNECTION", style = MaterialTheme.typography.titleMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AssistChip(onClick = {}, label = { Text("LIVE FEED: NOT CONNECTED") })
                    AssistChip(onClick = {}, label = { Text("DEMO MODE") })
                }
                Text("Your app is not receiving live prices yet. A secure server connection to the Exness Trading API must be configured before live data or trading can work.")
            }
        }

        Text("Market", style = MaterialTheme.typography.titleMedium)
        OutlinedTextField(
            value = pair,
            onValueChange = { pair = it.uppercase(Locale.US) },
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
                    placeholder = { Text("Paste at least 30 prices, separated by commas") }
                )
                Button(
                    onClick = {
                        val tokens = closes.split(",", "\n", ";").map { it.trim() }.filter { it.isNotEmpty() }
                        val parsed = tokens.mapNotNull { it.toDoubleOrNull() }
                        if (parsed.size != tokens.size || parsed.any { !it.isFinite() || it <= 0.0 }) {
                            result = "WAIT"
                            detail = "Enter valid positive prices only. Separate each price with a comma or new line."
                        } else {
                            val analysis = analyze(parsed)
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
            }
        }

        Card {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("RISK CONTROLS — DEMO", style = MaterialTheme.typography.titleMedium)
                Text("Reference demo balance: $100")
                Text("Maximum planned risk per test: 1% ($1)")
                Text("No martingale. Pause testing after 2 consecutive losses. Record at least 100 demo outcomes.")
            }
        }

        Card {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("WHAT IS NOT CONNECTED YET", style = MaterialTheme.typography.titleMedium)
                Text("• Live Exness price streaming")
                Text("• Exness account balance and positions")
                Text("• Push notifications")
                Text("• Order placement or automatic trading")
                Text("These require a secure backend and approved API access. Never paste your Exness password, API secret, or private signing key into this app or GitHub.")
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
    if (values.size <= period) return Double.NaN
    val changes = values.zipWithNext { previous, current -> current - previous }.takeLast(period)
    val gains = changes.filter { it > 0.0 }.sum() / period
    val losses = changes.filter { it < 0.0 }.sum() / period
    if (losses == 0.0) return if (gains == 0.0) 50.0 else 100.0
    val relativeStrength = gains / losses
    return 100.0 - (100.0 / (1.0 + relativeStrength))
}

fun analyze(values: List<Double>): Pair<String, String> {
    if (values.size < 30) return "WAIT" to "Not enough data: provide at least 30 valid closing prices."
    val fast = ema(values, 9)
    val slow = ema(values, 21)
    val momentum = rsi(values)
    val last = values.last()
    val signal = when {
        fast > slow && momentum in 52.0..68.0 -> "CALL candidate"
        fast < slow && momentum in 32.0..48.0 -> "PUT candidate"
        else -> "WAIT — no clear setup"
    }
    val explanation = String.format(
        Locale.US,
        "Pair: %s • Closes: %d • Last: %.5f\nEMA 9: %.5f • EMA 21: %.5f • RSI 14: %.1f\nThis experimental filter is not validated for profitability.",
        last.toString(), values.size, last, fast, slow, momentum
    )
    return signal to explanation
}
