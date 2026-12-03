package com.personal.diecastgarage.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    hasKey: Boolean,
    keyHint: String,
    opusFallback: Boolean,
    onSaveKey: (String?) -> Unit,
    onOpusFallback: (Boolean) -> Unit,
    valueWebSearch: Boolean,
    valueThreshold: Float,
    onValueWebSearch: (Boolean) -> Unit,
    onValueThreshold: (Float) -> Unit,
    onBack: () -> Unit,
) {
    var keyInput by remember { mutableStateOf("") }
    var fallback by remember { mutableStateOf(opusFallback) }
    var webSearch by remember { mutableStateOf(valueWebSearch) }
    var threshold by remember { mutableStateOf(valueThreshold) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Settings") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            )
        },
    ) { pad ->
        Column(
            Modifier.padding(pad).padding(16.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Anthropic API key", style = MaterialTheme.typography.titleMedium)
            Text(
                if (hasKey) "A key is saved ($keyHint). It is stored encrypted on this phone and only sent to api.anthropic.com."
                else "No key saved. Create one at console.anthropic.com (API keys), add some prepaid credit, then paste it here.",
                style = MaterialTheme.typography.bodyMedium,
            )
            OutlinedTextField(
                value = keyInput, onValueChange = { keyInput = it.trim() },
                label = { Text(if (hasKey) "Replace key" else "API key (sk-ant-…)") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(enabled = keyInput.isNotBlank(), onClick = { onSaveKey(keyInput); keyInput = "" }) { Text("Save key") }
                if (hasKey) OutlinedButton(onClick = { onSaveKey(null) }) { Text("Remove key") }
            }

            HorizontalDivider()
            Text("Identification", style = MaterialTheme.typography.titleMedium)
            Text(
                "Each photo is first identified by Claude Sonnet 5.5 (about \$0.01–0.03 per photo).",
                style = MaterialTheme.typography.bodyMedium,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Re-check unsure cars with Claude Opus 5.5")
                    Text(
                        "Cars Sonnet can't name, or names with low confidence, are cropped and sent to Opus " +
                            "(about \$0.02–0.04 extra per car). Also used if Sonnet finds no cars at all.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Switch(checked = fallback, onCheckedChange = { fallback = it; onOpusFallback(it) })
            }

            HorizontalDivider()
            Text("Valuation", style = MaterialTheme.typography.titleMedium)
            Text(
                "\"Update values\" on the garage screen gives every new or stale car a quick estimate with Claude " +
                    "Sonnet 5.5 (about \$0.002 per car). Values older than 90 days count as stale.",
                style = MaterialTheme.typography.bodyMedium,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Check possibly valuable cars against web sales")
                    Text(
                        "Cars flagged as possibly valuable (Treasure Hunts, premium, early or rare versions) or estimated at " +
                            "or above the amount below get a web search of recent sales (about \$0.05–0.10 per car).",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Switch(checked = webSearch, onCheckedChange = { webSearch = it; onValueWebSearch(it) })
            }
            if (webSearch) {
                Text("Also search cars estimated at or above:", style = MaterialTheme.typography.bodyMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(3f, 5f, 10f, 20f).forEach { t ->
                        FilterChip(
                            selected = threshold == t,
                            onClick = { threshold = t; onValueThreshold(t) },
                            label = { Text("\$" + t.toInt()) },
                        )
                    }
                }
            }
        }
    }
}
