package com.personal.diecastgarage

import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.personal.diecastgarage.ui.GarageScreen
import com.personal.diecastgarage.ui.ReviewScreen
import com.personal.diecastgarage.ui.ScanStateDialogs
import com.personal.diecastgarage.ui.SettingsScreen
import com.personal.diecastgarage.ui.ValuationDialogs
import java.io.File

class MainActivity : ComponentActivity() {
    private val vm: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(
                colorScheme = if (isSystemInDarkTheme()) darkColorScheme(primary = Color(0xFFFF8A80))
                else lightColorScheme(primary = Color(0xFFD7263D)),
            ) {
                val cars by vm.cars.collectAsStateWithLifecycle()
                val scan by vm.scan.collectAsStateWithLifecycle()
                val hasKey by vm.hasKey.collectAsStateWithLifecycle()
                val valuation by vm.valuation.collectAsStateWithLifecycle()
                var showSettings by rememberSaveable { mutableStateOf(false) }

                // The camera app writes to a fixed file in our cache, shared through the FileProvider.
                val captureUri: Uri = remember {
                    val file = File(cacheDir, "captures/scan.jpg").apply { parentFile?.mkdirs() }
                    FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
                }
                val takePicture = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
                    if (ok) vm.scanPhoto(captureUri)
                }
                val pickPhoto = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
                    if (uri != null) vm.scanPhoto(uri)
                }

                val reviewing = scan as? ScanState.Reviewing
                if (reviewing != null) {
                    ReviewScreen(reviewing, onReview = vm::review, onCancel = vm::cancelReview)
                } else if (showSettings) {
                    BackHandler { showSettings = false }
                    SettingsScreen(
                        hasKey = hasKey,
                        keyHint = vm.keyHint(),
                        opusFallback = vm.settings.opusFallback,
                        valueWebSearch = vm.settings.valueWebSearch,
                        valueThreshold = vm.settings.valueSearchThreshold,
                        onValueWebSearch = { vm.settings.valueWebSearch = it },
                        onValueThreshold = { vm.settings.valueSearchThreshold = it },
                        onSaveKey = vm::saveApiKey,
                        onOpusFallback = { vm.settings.opusFallback = it },
                        onBack = { showSettings = false },
                    )
                } else {
                    GarageScreen(
                        cars = cars,
                        hasKey = hasKey,
                        onTakePhoto = { takePicture.launch(captureUri) },
                        onPickPhoto = {
                            pickPhoto.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                        },
                        onOpenSettings = { showSettings = true },
                        onUpdate = { car, manual -> vm.updateCar(car, manual) },
                        onDelete = { vm.deleteCar(it) },
                        onValue = { all -> vm.prepareValuation(all) },
                    )
                }
                ScanStateDialogs(
                    state = scan,
                    onReview = vm::review,
                    onCancelReview = vm::cancelReview,
                    onDismiss = vm::dismissScanMessage,
                )
                ValuationDialogs(state = valuation, onConfirm = vm::runValuation, onDismiss = vm::dismissValuation)
            }
        }
    }
}
