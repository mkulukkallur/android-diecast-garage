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

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val dao = GarageDb.get(app).cars()
    val settings = SettingsStore(app)

    val cars: StateFlow<List<Car>> = dao.all().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val _scan = MutableStateFlow<ScanState>(ScanState.Idle)
    val scan: StateFlow<ScanState> = _scan.asStateFlow()

    private val _hasKey = MutableStateFlow(settings.apiKey != null)
    val hasKey: StateFlow<Boolean> = _hasKey.asStateFlow()

    private var scanJob: Job? = null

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

    fun updateCar(car: Car) = viewModelScope.launch { dao.update(car) }

    fun deleteCar(car: Car) = viewModelScope.launch {
        dao.delete(car)
        car.photoPath?.let { withContext(Dispatchers.IO) { File(it).delete() } }
    }

    private fun costText(r: ScanResult) =
        if (r.costUsd > 0) " Scan cost about $" + String.format(java.util.Locale.US, "%.3f", r.costUsd) + "." else ""
}
