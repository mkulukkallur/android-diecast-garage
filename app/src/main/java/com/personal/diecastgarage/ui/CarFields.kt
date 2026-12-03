package com.personal.diecastgarage.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.personal.diecastgarage.scan.Confidence

/** Editable copy of a car's text fields, shared by the review dialog and the garage editor. */
class CarForm(
    brand: String, castingName: String, series: String, year: String, colour: String, notes: String,
) {
    var brand by mutableStateOf(brand)
    var castingName by mutableStateOf(castingName)
    var series by mutableStateOf(series)
    var year by mutableStateOf(year)
    var colour by mutableStateOf(colour)
    var notes by mutableStateOf(notes)
}

@Composable
fun CarFields(form: CarForm) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Field("Model / casting", form.castingName) { form.castingName = it }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Field("Brand", form.brand, Modifier.weight(1f)) { form.brand = it }
            Field("Year", form.year, Modifier.weight(0.6f)) { form.year = it }
        }
        Field("Series", form.series) { form.series = it }
        Field("Colour", form.colour) { form.colour = it }
        Field("Notes", form.notes, singleLine = false) { form.notes = it }
    }
}

@Composable
private fun Field(
    label: String, value: String, modifier: Modifier = Modifier.fillMaxWidth(), singleLine: Boolean = true,
    onChange: (String) -> Unit,
) = OutlinedTextField(
    value = value, onValueChange = onChange, label = { Text(label) }, singleLine = singleLine,
    modifier = modifier, maxLines = if (singleLine) 1 else 3,
)

@Composable
fun ConfidenceBadge(confidence: Confidence, by: String) {
    val (bg, text) = when (confidence) {
        Confidence.HIGH -> Color(0xFF2E7D32) to "Sure"
        Confidence.MEDIUM -> Color(0xFF558B2F) to "Fairly sure"
        Confidence.LOW -> Color(0xFFEF6C00) to "Unsure"
        Confidence.UNIDENTIFIED -> Color(0xFFC62828) to "Not identified"
    }
    Surface(color = bg, shape = MaterialTheme.shapes.small) {
        Text(
            "$text · $by", color = Color.White, style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
        )
    }
}
