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
import androidx.compose.material.icons.Icons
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
    onUpdate: (Car) -> Unit,
    onDelete: (Car) -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    var brandFilter by rememberSaveable { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf<Car?>(null) }

    val brands = remember(cars) {
        cars.map { it.brand.ifBlank { "Unknown" } }.groupingBy { it }.eachCount()
            .entries.sortedByDescending { it.value }.map { it.key }
    }
    val shown = remember(cars, query, brandFilter) {
        val words = query.trim().lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
        cars.filter { c ->
            (brandFilter == null || c.brand.ifBlank { "Unknown" } == brandFilter) &&
                words.all { w ->
                    listOf(c.castingName, c.brand, c.series, c.year, c.colour, c.notes).any { it.lowercase().contains(w) }
                }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Garage (${cars.size})") },
                actions = {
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
            onSave = { onUpdate(it); editing = null },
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
private fun EditCarDialog(car: Car, onSave: (Car) -> Unit, onDelete: () -> Unit, onClose: () -> Unit) {
    val form = remember(car.id) { CarForm(car.brand, car.castingName, car.series, car.year, car.colour, car.notes) }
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
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onSave(
                    car.copy(
                        brand = form.brand.trim(), castingName = form.castingName.trim(), series = form.series.trim(),
                        year = form.year.trim(), colour = form.colour.trim(), notes = form.notes.trim(),
                    )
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
