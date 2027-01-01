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
        setContent { MaterialTheme { SignalDesk() } }
    }
}

@Composable
fun SignalDesk() {
    var pair by remember { mutableStateOf("EUR/USD") }
    var closes by remember { mutableStateOf("") }
    var result by remember { mutableStateOf("WAIT") }
    var detail by remember {
        mutableStateOf("Enter at least 30 one-minute closing prices, oldest first, separated by commas.")
    }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("POCKET OPTION", style = MaterialTheme.typography.labelLarge)
        Text("Signal Desk", style = MaterialTheme.typography.headlineLarge)
        Text("Forex • 1-minute analysis • Signals only")
        HorizontalDivider()

        OutlinedTextField(
            value = pair,
            onValueChange = { pair = it.uppercase(Locale.US) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text("Market pair (example: EUR/USD)") }
        )

        OutlinedTextField(
            value = closes,
            onValueChange = { closes = it },
            modifier = Modifier.fillMaxWidth().height(160.dp),
            label = { Text("1-minute closing prices") },
            placeholder = { Text("Oldest to newest, comma-separated") }
        )

        Text("Demo balance reference: $100 • Suggested risk cap: 1% ($1)")
        Button(
            onClick = {
                val tokens = closes.split(",", "\n", ";").map { it.trim() }.filter { it.isNotEmpty() }
                val parsed = tokens.mapNotNull { it.toDoubleOrNull() }
                if (parsed.size != tokens.size || parsed.any { !it.isFinite() || it <= 0.0 }) {
                    result = "WAIT"
                    detail = "Please enter only positive numeric prices separated by commas, with no missing or invalid values."
                } else {
                    val analysis = analyze(parsed)
                    result = analysis.first
                    detail = analysis.second
                }
            },
            modifier = Modifier.fillMaxWidth()
        ) { Text("ANALYZE MARKET") }

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("SIGNAL", style = MaterialTheme.typography.labelLarge)
                Text(result, style = MaterialTheme.typography.headlineMedium)
                Text(detail)
            }
        }

        Text("Risk discipline", style = MaterialTheme.typography.titleMedium)
        Text("Never use martingale. A 1% reference risk cap on a $100 demo balance is $1. Skip unclear setups and stop after 2 consecutive losses during testing.")
        Text("Important: this app does not connect to Pocket Option, fetch live prices, place trades, or send alerts. Paste verified prices manually.")
        Text("The EMA/RSI rule is experimental and unvalidated. A signal is not a prediction or guarantee. Test on demo and record at least 100 outcomes before considering any real-money use.")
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
    if (values.size < 30) {
        return "WAIT" to "Not enough data: provide at least 30 valid closing prices."
    }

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
        "Pair closes: %d • Last: %.5f\nEMA 9: %.5f • EMA 21: %.5f • RSI 14: %.1f\nRule: EMA trend plus RSI confirmation. This simple filter is unvalidated and may perform poorly on 1-minute binary options.",
        values.size, last, fast, slow, momentum
    )
    return signal to explanation
}
