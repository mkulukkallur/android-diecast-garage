package com.personal.diecastgarage.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextDecoration
import java.text.DateFormat
import java.util.Date
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.personal.diecastgarage.data.Car
import java.io.File

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun GarageScreen(
    cars: List<Car>,
    hasKey: Boolean,
    onTakePhoto: () -> Unit,
    onPickPhoto: () -> Unit,
    onOpenSettings: () -> Unit,
    onUpdate: (Car, Boolean) -> Unit,
    onDelete: (Car) -> Unit,
    onValue: (all: Boolean) -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    var brandFilter by rememberSaveable { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf<Car?>(null) }
    var sort by rememberSaveable { mutableStateOf(Sort.NEWEST) }
    var sortMenu by remember { mutableStateOf(false) }

    val brands = remember(cars) {
        cars.map { it.brand.ifBlank { "Unknown" } }.groupingBy { it }.eachCount()
            .entries.sortedByDescending { it.value }.map { it.key }
    }
    val shown = remember(cars, query, brandFilter, sort) {
        val words = query.trim().lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
        cars.filter { c ->
            (brandFilter == null || c.brand.ifBlank { "Unknown" } == brandFilter) &&
                words.all { w ->
                    listOf(c.castingName, c.brand, c.series, c.year, c.colour, c.notes).any { it.lowercase().contains(w) }
                }
        }.let { list ->
            when (sort) {
                Sort.NEWEST -> list
                Sort.VALUE -> list.sortedByDescending { it.valueHigh ?: -1.0 }
                Sort.NAME -> list.sortedBy { it.castingName.lowercase() }
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Garage (${cars.size})") },
                actions = {
                    Box {
                        IconButton(onClick = { sortMenu = true }) { Icon(Icons.AutoMirrored.Filled.Sort, "Sort") }
                        DropdownMenu(expanded = sortMenu, onDismissRequest = { sortMenu = false }) {
                            Sort.entries.forEach { o ->
                                DropdownMenuItem(
                                    text = { Text((if (o == sort) "✓ " else "   ") + o.label) },
                                    onClick = { sort = o; sortMenu = false },
                                )
                            }
                        }
                    }
                    IconButton(onClick = onOpenSettings) { Icon(Icons.Default.Settings, "Settings") }
                },
            )
        },
        floatingActionButton = {
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                SmallFloatingActionButton(onClick = onPickPhoto) { Icon(Icons.Default.PhotoLibrary, "Scan a photo from the gallery") }
                ExtendedFloatingActionButton(
                    onClick = onTakePhoto,
                    icon = { Icon(Icons.Default.PhotoCamera, null) },
                    text = { Text(if (hasKey) "Scan cars" else "Demo scan") },
                )
            }
        },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            if (!hasKey) {
                Text(
                    "No API key yet: scans use a demo answer. Add your Anthropic key in Settings for real identification.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp).clickable(onClick = onOpenSettings),
                )
            }
            if (cars.isNotEmpty()) {
                ValueSummaryCard(cars, hasKey, onUpdate = { onValue(false) }, onRevalueAll = { onValue(true) })
            }
            OutlinedTextField(
                value = query, onValueChange = { query = it },
                placeholder = { Text("Search model, series, colour, notes…") },
                leadingIcon = { Icon(Icons.Default.Search, null) },
                trailingIcon = {
                    if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(Icons.Default.Clear, "Clear") }
                },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
            )
            if (brands.size > 1) {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    item { FilterChip(selected = brandFilter == null, onClick = { brandFilter = null }, label = { Text("All") }) }
                    items(brands) { b ->
                        FilterChip(
                            selected = brandFilter == b,
                            onClick = { brandFilter = if (brandFilter == b) null else b },
                            label = { Text(b) },
                        )
                    }
                }
            }
            if (shown.isEmpty()) {
                Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
                    Text(
                        if (cars.isEmpty()) "Your garage is empty.\nTap \"Scan cars\" and photograph one or more cars."
                        else "No cars match.",
                        style = MaterialTheme.typography.bodyLarge,
                    )
                }
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(160.dp),
                    contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 140.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(shown, key = { it.id }) { car -> CarCard(car) { editing = car } }
                }
            }
        }
    }

    editing?.let { car ->
        EditCarDialog(
            car = car,
            onSave = { c, manual -> onUpdate(c, manual); editing = null },
            onDelete = { onDelete(car); editing = null },
            onClose = { editing = null },
        )
    }
}

@Composable
private fun CarCard(car: Car, onClick: () -> Unit) {
    Card(Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        AsyncImage(
            model = car.photoPath?.let { File(it) },
            contentDescription = car.castingName,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxWidth().aspectRatio(4f / 3f),
        )
        Column(Modifier.padding(8.dp)) {
            Text(
                car.castingName.ifBlank { "Unnamed car" }, fontWeight = FontWeight.Bold,
                maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            Text(
                listOf(car.brand, car.year).filter { it.isNotBlank() }.joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
            )
            valueRange(car)?.let { v ->
                Text(
                    v + when (car.valueMethod) { "web" -> " · sales"; "manual" -> " · set by you"; else -> " · est." },
                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            if (car.series.isNotBlank()) {
                Text(car.series, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            val sub = listOf(car.colour, car.notes).filter { it.isNotBlank() }.joinToString(" · ")
            if (sub.isNotBlank()) {
                Text(
                    sub, style = MaterialTheme.typography.labelSmall, color = Color.Gray,
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun EditCarDialog(car: Car, onSave: (Car, Boolean) -> Unit, onDelete: () -> Unit, onClose: () -> Unit) {
    val form = remember(car.id) { CarForm(car.brand, car.castingName, car.series, car.year, car.colour, car.notes) }
    fun num(d: Double?) = d?.let { if (it == Math.floor(it)) it.toLong().toString() else it.toString() } ?: ""
    var low by remember(car.id) { mutableStateOf(num(car.valueLow)) }
    var high by remember(car.id) { mutableStateOf(num(car.valueHigh)) }
    val uri = LocalUriHandler.current
    var confirmDelete by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Edit car") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                AsyncImage(
                    model = car.photoPath?.let { File(it) }, contentDescription = null,
                    contentScale = ContentScale.Fit, modifier = Modifier.fillMaxWidth().aspectRatio(4f / 3f),
                )
                Text("Identified by ${car.identifiedBy} (${car.confidence})", style = MaterialTheme.typography.labelSmall)
                CarFields(form)
                HorizontalDivider()
                Text("Value (loose, very good, USD)", style = MaterialTheme.typography.titleSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = low, onValueChange = { low = it }, label = { Text("Low $") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = high, onValueChange = { high = it }, label = { Text("High $") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f),
                    )
                }
                val how = when (car.valueMethod) {
                    "web" -> "From recent sales found on the web"
                    "estimate" -> "Quick estimate (no web search)"
                    "manual" -> "Set by you (not changed by valuation runs)"
                    else -> "Not valued yet"
                }
                val date = car.valuedAt?.let { " · " + DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(it)) } ?: ""
                Text(how + date, style = MaterialTheme.typography.labelSmall)
                if (car.valueNote.isNotBlank()) Text(car.valueNote, style = MaterialTheme.typography.bodySmall)
                car.valueSources.lines().filter { it.isNotBlank() }.forEach { link ->
                    Text(
                        link.removePrefix("https://").removePrefix("www.").take(60),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary,
                        textDecoration = TextDecoration.Underline,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.clickable { runCatching { uri.openUri(link) } },
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val lo = low.trim().replace(",", ".").removePrefix("$").toDoubleOrNull()
                val hi = high.trim().replace(",", ".").removePrefix("$").toDoubleOrNull()
                val manual = (lo != car.valueLow || hi != car.valueHigh) && lo != null
                val edited = car.copy(
                    brand = form.brand.trim(), castingName = form.castingName.trim(), series = form.series.trim(),
                    year = form.year.trim(), colour = form.colour.trim(), notes = form.notes.trim(),
                )
                onSave(
                    if (manual) edited.copy(valueLow = minOf(lo!!, hi ?: lo), valueHigh = maxOf(lo, hi ?: lo), valueNote = "")
                    else edited,
                    manual,
                )
            }) { Text("Save") }
        },
        dismissButton = {
            Row {
                TextButton(onClick = { confirmDelete = true }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
                TextButton(onClick = onClose) { Text("Cancel") }
            }
        },
    )
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete this car?") },
            text = { Text("\"${car.castingName.ifBlank { "Unnamed car" }}\" and its photo will be removed from the garage.") },
            confirmButton = { TextButton(onClick = onDelete) { Text("Delete", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
}

enum class Sort(val label: String) { NEWEST("Newest first"), VALUE("Value, highest first"), NAME("Name A–Z") }
