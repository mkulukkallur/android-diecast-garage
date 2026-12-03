package com.personal.diecastgarage.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.personal.diecastgarage.ScanState

@Composable
fun ScanStateDialogs(
    state: ScanState,
    onReview: (com.personal.diecastgarage.scan.CarGuess?) -> Unit,
    onCancelReview: () -> Unit,
    onDismiss: () -> Unit,
) {
    when (state) {
        ScanState.Idle -> Unit
        is ScanState.Working -> AlertDialog(
            onDismissRequest = {},
            properties = DialogProperties(dismissOnClickOutside = false),
            confirmButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
            title = { Text("Scanning") },
            text = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(28.dp))
                    Spacer(Modifier.size(16.dp))
                    Text(state.message)
                }
            },
        )
        is ScanState.Reviewing -> ReviewDialog(state, onReview, onCancelReview)
        is ScanState.Done -> AlertDialog(
            onDismissRequest = onDismiss,
            confirmButton = { TextButton(onClick = onDismiss) { Text("OK") } },
            title = { Text("Scan finished") },
            text = { Text(state.message) },
        )
        is ScanState.Failed -> AlertDialog(
            onDismissRequest = onDismiss,
            confirmButton = { TextButton(onClick = onDismiss) { Text("OK") } },
            title = { Text("Scan failed") },
            text = { Text(state.message) },
        )
    }
}

/** One dialog per detected car: Add (with any edits) or Skip. */
@Composable
private fun ReviewDialog(
    state: ScanState.Reviewing,
    onReview: (com.personal.diecastgarage.scan.CarGuess?) -> Unit,
    onCancel: () -> Unit,
) {
    val pending = state.cars[state.index]
    val g = pending.guess
    // New form for each car (keyed by index).
    val form = remember(state.index, g) { CarForm(g.brand, g.castingName, g.series, g.year, g.colour, g.notes) }
    AlertDialog(
        onDismissRequest = {},
        properties = DialogProperties(dismissOnClickOutside = false, usePlatformDefaultWidth = false),
        modifier = Modifier.padding(16.dp),
        title = { Text("Car ${state.index + 1} of ${state.cars.size}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Image(
                    bitmap = remember(state.index) { pending.crop.asImageBitmap() },
                    contentDescription = "Photo of the detected car",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxWidth().heightIn(max = 220.dp),
                )
                ConfidenceBadge(g.confidence, g.identifiedBy)
                if (g.confidence.needsSecondOpinion) {
                    Text(
                        "Check the details below before adding.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                CarFields(form)
            }
        },
        confirmButton = {
            Button(onClick = {
                onReview(
                    g.copy(
                        brand = form.brand.trim(), castingName = form.castingName.trim(), series = form.series.trim(),
                        year = form.year.trim(), colour = form.colour.trim(), notes = form.notes.trim(),
                    )
                )
            }) { Text("Add to garage") }
        },
        dismissButton = {
            Row {
                TextButton(onClick = onCancel) { Text("Stop") }
                OutlinedButton(onClick = { onReview(null) }) { Text("Skip") }
            }
        },
    )
}
