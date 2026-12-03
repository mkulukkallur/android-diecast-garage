package com.personal.diecastgarage.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.personal.diecastgarage.ValuationState
import com.personal.diecastgarage.data.Car
import java.text.DateFormat
import java.util.Date
import java.util.Locale

fun money(d: Double): String = when {
    d >= 100 -> String.format(Locale.US, "$%,.0f", d)
    d >= 10 -> String.format(Locale.US, "$%.0f", d)
    else -> String.format(Locale.US, "$%.2f", d).replace(".00", "")
}

fun valueRange(car: Car): String? =
    if (!car.hasValue) null
    else if (car.valueLow == car.valueHigh) money(car.valueLow!!)
    else "${money(car.valueLow!!)}–${money(car.valueHigh!!)}"

/** Total value range, valued count and last update, shown above the grid. */
@Composable
fun ValueSummaryCard(cars: List<Car>, hasKey: Boolean, onUpdate: () -> Unit, onRevalueAll: () -> Unit) {
    val valued = cars.filter { it.hasValue }
    val low = valued.sumOf { it.valueLow!! }
    val high = valued.sumOf { it.valueHigh!! }
    val last = valued.mapNotNull { it.valuedAt }.maxOrNull()
    val needing = cars.count { it.valueMethod != "manual" && it.valuedAt == null }
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                if (valued.isEmpty()) "Garage value: not valued yet"
                else "Garage value: ${money(low)} – ${money(high)}",
                fontWeight = FontWeight.Bold,
            )
            Text(
                buildString {
                    append("${valued.size} of ${cars.size} cars valued")
                    if (last != null) append(" · updated ${DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(last))}")
                    if (needing > 0 && valued.isNotEmpty()) append(" · $needing new or edited")
                    append(". Loose, very good condition, USD.")
                },
                style = MaterialTheme.typography.bodySmall,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onUpdate, enabled = hasKey && cars.isNotEmpty()) { Text("Update values") }
                TextButton(onClick = onRevalueAll, enabled = hasKey && valued.isNotEmpty()) { Text("Re-value all") }
            }
            if (!hasKey) Text("Valuation needs an API key (Settings).", style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
fun ValuationDialogs(state: ValuationState, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    when (state) {
        ValuationState.Idle -> Unit
        is ValuationState.Confirm -> AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text(if (state.all) "Re-value all cars?" else "Update values?") },
            text = {
                Text(
                    "${state.cars.size} car(s) will be valued with Claude Sonnet 5.5: a quick estimate for each, " +
                        "then a web search of recent sales for cars that may be worth more.\n\n" +
                        "Estimated cost: about ${money(state.costLow)}–${money(state.costHigh)}, charged to your Anthropic account."
                )
            },
            confirmButton = { Button(onClick = onConfirm) { Text("Value ${state.cars.size}") } },
            dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        )
        is ValuationState.Working -> AlertDialog(
            onDismissRequest = {},
            properties = DialogProperties(dismissOnClickOutside = false),
            title = { Text("Valuing garage") },
            text = {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(28.dp))
                        Spacer(Modifier.size(16.dp))
                        Text(state.message)
                    }
                    Spacer(Modifier.size(8.dp))
                    Text("Values are saved as they arrive, so stopping keeps what's done.", style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = { OutlinedButton(onClick = onDismiss) { Text("Stop") } },
        )
        is ValuationState.Done -> AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("Valuation") },
            text = { Text(state.message) },
            confirmButton = { TextButton(onClick = onDismiss) { Text("OK") } },
        )
    }
}
