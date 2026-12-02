package com.prochainpassage

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.prochainpassage.ui.BoardScreen
import com.prochainpassage.ui.HomeScreen
import com.prochainpassage.ui.LinesScreen

val LOCATION_PERMISSIONS =
    arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)

class MainActivity : ComponentActivity() {
    private val vm: AppViewModel by viewModels()

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        openFromWidget(intent)
    }

    /** prochainpassage://board/{stationId}/{lineId} */
    private fun openFromWidget(intent: Intent) {
        val path = intent.data?.takeIf { it.scheme == "prochainpassage" }?.pathSegments ?: return
        if (path.size == 2) vm.openFavourite(path[0], path[1])
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) openFromWidget(intent)
        setContent {
            MaterialTheme(
                if (isSystemInDarkTheme()) darkColorScheme(primary = Color(0xFFFFC233))
                else lightColorScheme(primary = Color(0xFF14213D))
            ) {
                // Asked at every launch until precise location is allowed. Android itself stops showing
                // the dialog after repeated refusals; the board then offers the system settings.
                val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {}
                var asked by rememberSaveable { mutableStateOf(false) }
                LaunchedEffect(Unit) {
                    val precise = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                    if (!asked && precise != PackageManager.PERMISSION_GRANTED) ask.launch(LOCATION_PERMISSIONS)
                    asked = true
                }
                LaunchedEffect(Unit) { repeatOnLifecycle(Lifecycle.State.RESUMED) { vm.followLocation() } }
                BackHandler(enabled = vm.screen != Screen.Home) { vm.back() }
                when (val s = vm.screen) {
                    Screen.Home -> HomeScreen(vm)
                    is Screen.Lines -> LinesScreen(vm, s.station)
                    is Screen.Board -> BoardScreen(vm, s)
                }
            }
        }
    }
}
