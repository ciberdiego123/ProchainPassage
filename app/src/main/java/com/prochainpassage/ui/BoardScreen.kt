package com.prochainpassage.ui

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.prochainpassage.AppViewModel
import com.prochainpassage.BoardState
import com.prochainpassage.LOCATION_PERMISSIONS
import com.prochainpassage.LoadError
import com.prochainpassage.R
import com.prochainpassage.Screen
import com.prochainpassage.Walk
import com.prochainpassage.data.Departure
import com.prochainpassage.data.Mode
import com.prochainpassage.data.leaveIn
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val clock = DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneId.of("Europe/Paris"))
private val Amber = Color(0xFFFFC233)
private val Alert = Color(0xFFFF8A80)

/** Panel colours evoking each kind of station screen. */
private fun panelColor(mode: Mode) = when {
    mode.isTrain -> Color(0xFF0B2A5B)
    mode == Mode.BUS -> Color(0xFF111111)
    else -> Color(0xFF14213D)
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun BoardScreen(vm: AppViewModel, s: Screen.Board) {
    val state = vm.board
    val mode = s.stop.line.mode
    var attempt by remember { mutableIntStateOf(0) }
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(s, attempt) { owner.repeatOnLifecycle(Lifecycle.State.RESUMED) { vm.poll(s.stop) } }
    val now by produceState(Instant.now()) {
        while (true) {
            value = Instant.now()
            delay(5_000)
        }
    }
    val shown = state.departures.filter {
        (state.selected.isEmpty() || it.destination in state.selected) && (it.atStop || it.time > now.minusSeconds(20))
    }.take(20)

    Scaffold(topBar = {
        TopAppBar(
            title = { Text(s.station.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            navigationIcon = { BackButton(vm) },
            actions = {
                val favourite = vm.isFavourite(s)
                val label = stringResource(if (favourite) R.string.remove_favourite else R.string.add_favourite)
                TextButton(onClick = { vm.toggleFavourite(s) }, Modifier.semantics { contentDescription = label }) {
                    Text(if (favourite) "★" else "☆", fontSize = 24.sp)
                }
            },
        )
    }) { pad ->
        LazyColumn(Modifier.padding(pad).fillMaxSize().padding(horizontal = 12.dp)) {
            if (vm.isSample) item {
                Text(
                    stringResource(R.string.sample),
                    Modifier.fillMaxWidth().background(Color(0xFFB00020), RoundedCornerShape(8.dp)).padding(12.dp),
                    color = Color.White, fontWeight = FontWeight.Bold,
                )
            }
            item {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(state.selected.isEmpty(), { vm.toggleDestination(null) },
                        { Text(stringResource(R.string.all_directions)) })
                    state.destinations.sorted().forEach { d ->
                        FilterChip(d in state.selected, { vm.toggleDestination(d) }, { Text(d) })
                    }
                }
            }
            item { LeaveHint(vm.walkTo(s.station), shown, now) }
            if (state.error != null) item { ErrorRow(state) { attempt++ } }
            item {
                Row(
                    Modifier.fillMaxWidth()
                        .background(panelColor(mode), RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp)).padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    LineBadge(s.stop.line)
                    Text(stringResource(mode.label()), Modifier.weight(1f), color = Color.White, fontWeight = FontWeight.Bold)
                    Text(clock.format(now), color = Color.White, fontFamily = FontFamily.Monospace, fontSize = 18.sp)
                }
            }
            items(shown) { d ->
                Column(Modifier.fillMaxWidth().background(panelColor(mode))) {
                    HorizontalDivider(color = Color.White.copy(alpha = 0.15f))
                    if (mode.isTrain) TrainRow(d) else MinutesRow(d, now)
                }
            }
            item {
                Column(
                    Modifier.fillMaxWidth()
                        .background(panelColor(mode), RoundedCornerShape(bottomStart = 12.dp, bottomEnd = 12.dp)).padding(12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    val updated = state.updated
                    if (updated == null && state.error == null) CircularProgressIndicator(color = Amber)
                    if (updated != null && shown.isEmpty()) Text(stringResource(R.string.no_departures), color = Color.White)
                    if (updated != null) Text(
                        stringResource(R.string.updated, clock.format(updated)),
                        color = Color.White.copy(alpha = 0.7f), fontSize = 12.sp,
                    )
                }
            }
        }
    }
}

/** Metro, tram and bus: destination and minutes, as on the platform or bus-stop display. */
@Composable
private fun MinutesRow(d: Departure, now: Instant) {
    Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(d.destination, color = Color.White, fontSize = 18.sp, maxLines = 2)
            Note(d)
        }
        if (d.cancelled) return@Row
        if (d.atStop) {
            Text(stringResource(R.string.at_platform), color = Amber, fontWeight = FontWeight.Bold)
        } else {
            Text("${d.minutes(now)}", color = Amber, fontSize = 34.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
            Text(" " + stringResource(R.string.min), color = Amber)
        }
    }
}

/** RER, Transilien and TER: clock time, train code, destination and platform. */
@Composable
private fun TrainRow(d: Departure) {
    Row(
        Modifier.fillMaxWidth().padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column {
            Text(
                clock.format(d.time), color = Amber, fontSize = 22.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace,
                textDecoration = if (d.cancelled) TextDecoration.LineThrough else null,
            )
            if (d.trainCode != null) Text(d.trainCode, color = Color.White.copy(alpha = 0.8f), fontFamily = FontFamily.Monospace)
        }
        Column(Modifier.weight(1f)) {
            Text(d.destination, color = Color.White, fontSize = 18.sp, maxLines = 2)
            Note(d)
        }
        if (d.platform != null) Box(Modifier.background(Color.White, RoundedCornerShape(4.dp)).padding(8.dp, 4.dp)) {
            Text(stringResource(R.string.platform, d.platform), color = Color.Black, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun Note(d: Departure) {
    when {
        d.cancelled -> Text(stringResource(R.string.cancelled), color = Alert, fontWeight = FontWeight.Bold)
        !d.realtime -> Text(stringResource(R.string.scheduled), color = Color.White.copy(alpha = 0.7f), fontSize = 13.sp)
        d.delayMinutes() >= 2 -> Text(stringResource(R.string.delayed, d.delayMinutes()), color = Alert, fontSize = 13.sp)
    }
}

/** When to leave. Without a usable position there is no advice rather than a made-up walking time. */
@Composable
private fun LeaveHint(walk: Walk, shown: List<Departure>, now: Instant) {
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        when (walk) {
            is Walk.Known -> {
                val next = shown.firstNotNullOfOrNull { d -> leaveIn(d, walk.minutes, now)?.let { d to it } }
                val text = when {
                    shown.isEmpty() -> null
                    next == null -> stringResource(R.string.cannot_catch)
                    else -> {
                        val (d, wait) = next
                        val what = "${clock.format(d.time)} ${d.destination}"
                        if (wait == 0L) stringResource(R.string.leave_now, what)
                        else stringResource(R.string.leave_in, wait.toInt(), what)
                    }
                }
                if (text != null) Text(text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(stringResource(R.string.walk, walk.minutes, walk.metres))
            }
            Walk.Locating -> Text(stringResource(R.string.locating))
            Walk.Unavailable -> Text(stringResource(R.string.no_location), color = MaterialTheme.colorScheme.error)
            is Walk.TooFar -> Text(stringResource(R.string.walk_far, walk.metres / 1000.0))
            is Walk.Imprecise -> {
                Text(stringResource(R.string.walk_imprecise, walk.accuracy), color = MaterialTheme.colorScheme.error)
                AllowLocation()
            }
            Walk.NoPermission -> {
                Text(stringResource(R.string.walk_permission))
                AllowLocation()
            }
        }
    }
}

@Composable
private fun AllowLocation() {
    val activity = LocalActivity.current ?: return
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
        val precise = Manifest.permission.ACCESS_FINE_LOCATION
        // Refused without a dialog: only the system settings can change it now.
        if (granted[precise] != true && !activity.shouldShowRequestPermissionRationale(precise)) {
            activity.startActivity(Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", activity.packageName, null)))
        }
    }
    OutlinedButton(onClick = { ask.launch(LOCATION_PERMISSIONS) }) { Text(stringResource(R.string.allow_location)) }
}

@Composable
private fun ErrorRow(state: BoardState, onRetry: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(
                when (state.error) {
                    LoadError.KEY -> stringResource(R.string.err_key)
                    LoadError.QUOTA -> stringResource(R.string.err_quota)
                    LoadError.HTTP -> stringResource(R.string.err_http, state.httpCode)
                    LoadError.DATA -> stringResource(R.string.err_data)
                    else -> stringResource(R.string.err_network)
                },
                color = MaterialTheme.colorScheme.error,
            )
            if (state.departures.isNotEmpty()) Text(stringResource(R.string.stale), color = MaterialTheme.colorScheme.error)
        }
        TextButton(onRetry) { Text(stringResource(R.string.retry)) }
    }
}
