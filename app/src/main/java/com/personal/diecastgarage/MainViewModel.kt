package com.personal.diecastgarage

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.anthropic.client.okhttp.AnthropicOkHttpClient
import com.personal.diecastgarage.data.Car
import com.personal.diecastgarage.data.GarageDb
import com.personal.diecastgarage.data.SettingsStore
import com.personal.diecastgarage.scan.CarGuess
import com.personal.diecastgarage.scan.CarIdentifier
import com.personal.diecastgarage.scan.DemoScan
import com.personal.diecastgarage.scan.PhotoTools
import com.personal.diecastgarage.scan.ScanResult
import com.personal.diecastgarage.valuation.CarToValue
import com.personal.diecastgarage.valuation.CarValue
import com.personal.diecastgarage.valuation.GarageValuer
import com.personal.diecastgarage.valuation.ValueMethod
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** One car awaiting the user's Accept / Edit / Skip decision. */
data class PendingCar(val guess: CarGuess, val crop: Bitmap)

sealed interface ScanState {
    data object Idle : ScanState
    data class Working(val message: String) : ScanState
    data class Reviewing(val cars: List<PendingCar>, val index: Int, val added: Int, val result: ScanResult) : ScanState
    data class Done(val message: String) : ScanState
    data class Failed(val message: String) : ScanState
}

sealed interface ValuationState {
    data object Idle : ValuationState
    /** Asks before spending money: how many cars, and a rough cost range. */
    data class Confirm(val cars: List<Car>, val all: Boolean, val costLow: Double, val costHigh: Double) : ValuationState
    data class Working(val message: String) : ValuationState
    data class Done(val message: String) : ValuationState
}

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val dao = GarageDb.get(app).cars()
    val settings = SettingsStore(app)

    val cars: StateFlow<List<Car>> = dao.all().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val _scan = MutableStateFlow<ScanState>(ScanState.Idle)
    val scan: StateFlow<ScanState> = _scan.asStateFlow()

    private val _hasKey = MutableStateFlow(settings.apiKey != null)
    val hasKey: StateFlow<Boolean> = _hasKey.asStateFlow()

    private var scanJob: Job? = null

    private val _valuation = MutableStateFlow<ValuationState>(ValuationState.Idle)
    val valuation: StateFlow<ValuationState> = _valuation.asStateFlow()
    private var valuationJob: Job? = null

    /**
     * Picks the cars to value and asks for confirmation. Manual values are never touched.
     * all = false: only cars never valued, edited since, or valued more than [SettingsStore.valueStaleDays] ago.
     */
    fun prepareValuation(all: Boolean) {
        val staleBefore = System.currentTimeMillis() - settings.valueStaleDays * 24L * 3600 * 1000
        val list = cars.value.filter { c ->
            c.valueMethod != ValueMethod.MANUAL && (all || c.valuedAt == null || c.valuedAt < staleBefore)
        }
        if (list.isEmpty()) {
            _valuation.value = ValuationState.Done(
                if (cars.value.isEmpty()) "The garage is empty."
                else "All values are up to date (valued in the last ${settings.valueStaleDays} days). " +
                    "Use \"Re-value all\" to refresh anyway."
            )
            return
        }
        val n = list.size
        // Quick estimate ~$0.002/car; typically 10-30% of cars get a web check at ~$0.05-0.10 each.
        val (lo, hi) = if (settings.valueWebSearch) (n * 0.002 + n * 0.10 * 0.05) to (n * 0.004 + n * 0.30 * 0.10)
        else (n * 0.002) to (n * 0.004)
        _valuation.value = ValuationState.Confirm(list, all, lo, hi)
    }

    fun runValuation() {
        val confirm = _valuation.value as? ValuationState.Confirm ?: return
        val key = settings.apiKey ?: run {
            _valuation.value = ValuationState.Done("Add your Anthropic API key in Settings first.")
            return
        }
        valuationJob?.cancel()
        valuationJob = viewModelScope.launch {
            _valuation.value = ValuationState.Working("Starting…")
            try {
                val summary = withContext(Dispatchers.IO) {
                    val client = AnthropicOkHttpClient.builder().apiKey(key).build()
                    try {
                        GarageValuer(
                            client,
                            webSearch = settings.valueWebSearch,
                            searchThreshold = settings.valueSearchThreshold.toDouble(),
                        ).value(
                            confirm.cars.map { CarToValue(it.id, it.brand, it.castingName, it.series, it.year, it.colour, it.notes) },
                            onProgress = { _valuation.value = ValuationState.Working(it) },
                            onResult = { v -> saveValue(v) },
                        )
                    } finally {
                        client.close()
                    }
                }
                val problems = if (summary.problems.isEmpty()) "" else "\n\nNot valued: " + summary.problems.joinToString("; ")
                _valuation.value = ValuationState.Done(
                    "Valued ${summary.valued} of ${confirm.cars.size} car(s); ${summary.searched} checked against web sales. " +
                        "Cost about $" + String.format(java.util.Locale.US, "%.2f", summary.costUsd) + "." + problems
                )
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                _valuation.value = ValuationState.Done("Valuation failed: ${e.message ?: e}")
            }
        }
    }

    private suspend fun saveValue(v: CarValue) {
        val car = dao.byId(v.id) ?: return
        if (car.valueMethod == ValueMethod.MANUAL) return // edited by hand while running
        dao.update(
            car.copy(
                valueLow = v.low, valueHigh = v.high, valueMethod = v.method, valueNote = v.note,
                valueSources = v.sources.joinToString("\n"), valuedAt = System.currentTimeMillis(),
            )
        )
    }

    fun dismissValuation() {
        if (_valuation.value is ValuationState.Working) valuationJob?.cancel()
        _valuation.value = ValuationState.Idle
    }

    fun saveApiKey(key: String?) {
        settings.apiKey = key
        _hasKey.value = settings.apiKey != null
    }

    fun keyHint(): String = settings.apiKey?.let { "…" + it.takeLast(4) } ?: ""

    fun scanPhoto(uri: Uri) {
        scanJob?.cancel()
        scanJob = viewModelScope.launch {
            _scan.value = ScanState.Working("Preparing photo…")
            try {
                val app = getApplication<Application>()
                val photo = withContext(Dispatchers.Default) { PhotoTools.loadUpright(app, uri) }
                val key = settings.apiKey
                val result = if (key == null) {
                    _scan.value = ScanState.Working("Demo scan (no API key saved)…")
                    delay(700)
                    DemoScan.result
                } else {
                    val useOpus = settings.opusFallback
                    // Everything that touches the network, including building and closing the client
                    // (closing shuts down TLS connections), runs off the main thread.
                    withContext(Dispatchers.IO) {
                        val upload = PhotoTools.scaledJpeg(photo)
                        val client = AnthropicOkHttpClient.builder().apiKey(key).build()
                        try {
                            CarIdentifier(client, useOpus).identify(
                                upload,
                                crops = { box -> PhotoTools.scaledJpeg(PhotoTools.crop(photo, box)) },
                                onProgress = { _scan.value = ScanState.Working(it) },
                            )
                        } finally {
                            client.close()
                        }
                    }
                }
                if (result.cars.isEmpty()) {
                    _scan.value = ScanState.Done("No cars found in that photo." + costText(result))
                    return@launch
                }
                val pending = withContext(Dispatchers.Default) {
                    result.cars.map { g -> PendingCar(g, g.box?.let { PhotoTools.crop(photo, it) } ?: photo) }
                }
                _scan.value = ScanState.Reviewing(pending, 0, 0, result)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                _scan.value = ScanState.Failed(e.message ?: e.toString())
            }
        }
    }

    /** Accept (possibly edited) or skip (guess == null) the car currently under review. */
    fun review(edited: CarGuess?) {
        val s = _scan.value as? ScanState.Reviewing ?: return
        viewModelScope.launch {
            var added = s.added
            if (edited != null) {
                val crop = s.cars[s.index].crop
                val path = withContext(Dispatchers.IO) { PhotoTools.saveCarPhoto(getApplication(), crop) }
                dao.insert(
                    Car(
                        brand = edited.brand, castingName = edited.castingName, series = edited.series,
                        year = edited.year, colour = edited.colour, notes = edited.notes, photoPath = path,
                        confidence = edited.confidence.name.lowercase(), identifiedBy = edited.identifiedBy,
                    )
                )
                added++
            }
            val next = s.index + 1
            _scan.value = if (next < s.cars.size) s.copy(index = next, added = added)
            else ScanState.Done("Added $added of ${s.cars.size} car(s)." + costText(s.result))
        }
    }

    fun cancelReview() {
        val s = _scan.value as? ScanState.Reviewing
        _scan.value = if (s != null) ScanState.Done("Added ${s.added} of ${s.cars.size} car(s)." + costText(s.result))
        else ScanState.Idle
    }

    fun dismissScanMessage() {
        scanJob?.cancel()
        _scan.value = ScanState.Idle
    }

    /**
     * Saves an edit. If the identification changed, the car is marked for re-valuing (unless its value is manual).
     * [manualValue] = true when the user typed the value themself.
     */
    fun updateCar(car: Car, manualValue: Boolean = false) = viewModelScope.launch {
        val old = dao.byId(car.id)
        val identityChanged = old != null && listOf(old.brand, old.castingName, old.series, old.year, old.colour, old.notes) !=
            listOf(car.brand, car.castingName, car.series, car.year, car.colour, car.notes)
        val saved = when {
            manualValue -> car.copy(valueMethod = ValueMethod.MANUAL, valueSources = "", valuedAt = System.currentTimeMillis())
            identityChanged && car.valueMethod != ValueMethod.MANUAL -> car.copy(valuedAt = null)
            else -> car
        }
        dao.update(saved)
    }

    fun deleteCar(car: Car) = viewModelScope.launch {
        dao.delete(car)
        car.photoPath?.let { withContext(Dispatchers.IO) { File(it).delete() } }
    }

    private fun costText(r: ScanResult) =
        if (r.costUsd > 0) " Scan cost about $" + String.format(java.util.Locale.US, "%.3f", r.costUsd) + "." else ""
}
