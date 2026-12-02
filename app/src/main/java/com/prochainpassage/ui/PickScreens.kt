package com.prochainpassage.ui

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.prochainpassage.AppViewModel
import com.prochainpassage.R
import com.prochainpassage.data.Line
import com.prochainpassage.data.Mode
import com.prochainpassage.data.Station

@StringRes
fun Mode.label() = when (this) {
    Mode.METRO -> R.string.METRO
    Mode.RER -> R.string.RER
    Mode.TRANSILIEN -> R.string.TRANSILIEN
    Mode.TRAM -> R.string.TRAM
    Mode.TER -> R.string.TER
    Mode.SHUTTLE -> R.string.SHUTTLE
    Mode.CABLE -> R.string.CABLE
    Mode.FUNICULAR -> R.string.FUNICULAR
    Mode.BUS -> R.string.BUS
}

@Composable
fun LineBadge(line: Line) {
    val shape = when (line.mode) {
        Mode.METRO -> CircleShape
        Mode.BUS -> RoundedCornerShape(2.dp)
        else -> RoundedCornerShape(8.dp)
    }
    Box(
        Modifier.widthIn(min = 30.dp).heightIn(min = 30.dp).background(Color(line.color), shape)
            .padding(horizontal = 6.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(line.name, color = Color(line.textColor), fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 1)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(vm: AppViewModel) {
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
        if (granted.values.any { it }) vm.locate() else vm.onLocation(null)
    }
    Scaffold(topBar = { TopAppBar(title = { Text(stringResource(R.string.app_name), fontWeight = FontWeight.Bold) }) }) { pad ->
        val stations = vm.stations
        if (stations == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            return@Scaffold
        }
        Column(Modifier.padding(pad).fillMaxSize()) {
            OutlinedTextField(
                value = vm.query, onValueChange = { vm.query = it }, singleLine = true,
                label = { Text(stringResource(R.string.search)) },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            )
            val results = remember(vm.query, stations) { stations.search(vm.query) }
            LazyColumn(Modifier.weight(1f)) {
                if (vm.query.isNotBlank()) {
                    if (results.isEmpty()) item { Text(stringResource(R.string.no_result), Modifier.padding(16.dp)) }
                    items(results, key = { it.id }) { StationRow(it, null) { vm.openStation(it) } }
                    return@LazyColumn
                }
                val favourites = vm.favourites.mapNotNull { f ->
                    val station = stations.find(f.stationId)
                    val stop = station?.lines?.find { it.line.id == f.lineId }
                    if (station == null || stop == null) null else Triple(f, station, stop)
                }
                if (favourites.isNotEmpty()) item { Header(stringResource(R.string.favourites)) }
                items(favourites) { (f, station, stop) ->
                    Row(
                        Modifier.fillMaxWidth()
                            .clickable { vm.openBoard(station, stop, f.destinations, fromHome = true) }
                            .padding(16.dp, 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        LineBadge(stop.line)
                        Column {
                            Text(station.name, fontWeight = FontWeight.SemiBold)
                            Text(
                                f.destinations.joinToString(" · ").ifEmpty { stringResource(R.string.all_directions) },
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
                item {
                    Header(stringResource(R.string.nearby))
                    OutlinedButton(
                        onClick = {
                            permission.launch(arrayOf(
                                Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION,
                            ))
                        },
                        modifier = Modifier.padding(horizontal = 16.dp),
                    ) { Text(stringResource(R.string.find_nearby)) }
                    if (vm.nothingNearby) Text(stringResource(R.string.nothing_nearby), Modifier.padding(16.dp, 8.dp))
                    if (vm.locationFailed) Text(stringResource(R.string.no_location), Modifier.padding(16.dp, 8.dp))
                }
                items(vm.nearby, key = { it.first.id }) { (s, metres) -> StationRow(s, metres) { vm.openStation(s) } }
                item {
                    Text(stringResource(R.string.attribution), Modifier.padding(16.dp), style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

@Composable
private fun Header(text: String) =
    Text(text, Modifier.padding(16.dp, 16.dp, 16.dp, 8.dp), style = MaterialTheme.typography.titleMedium)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StationRow(station: Station, metres: Int?, onClick: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(16.dp, 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(station.name, fontWeight = FontWeight.SemiBold)
        Text(
            listOfNotNull(station.town, metres?.let { if (it < 1000) "$it m" else "%.1f km".format(it / 1000.0) }).joinToString(" · "),
            style = MaterialTheme.typography.bodySmall,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            station.lines.take(10).forEach { LineBadge(it.line) }
            if (station.lines.size > 10) Text("+${station.lines.size - 10}", Modifier.align(Alignment.CenterVertically))
        }
    }
}

@Composable
fun BackButton(vm: AppViewModel) {
    val label = stringResource(R.string.back)
    TextButton(onClick = { vm.back() }, Modifier.semantics { contentDescription = label }) { Text("←", fontSize = 24.sp) }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun LinesScreen(vm: AppViewModel, station: Station) {
    Scaffold(topBar = { TopAppBar(title = { Text(station.name) }, navigationIcon = { BackButton(vm) }) }) { pad ->
        LazyColumn(Modifier.padding(pad).fillMaxSize()) {
            station.lines.groupBy { it.line.mode }.forEach { (mode, stops) ->
                item {
                    Header(stringResource(mode.label()))
                    FlowRow(
                        Modifier.padding(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        stops.forEach { stop ->
                            Box(
                                Modifier.heightIn(min = 48.dp).widthIn(min = 48.dp)
                                    .clickable { vm.openBoard(station, stop) },
                                contentAlignment = Alignment.Center,
                            ) { LineBadge(stop.line) }
                        }
                    }
                }
            }
        }
    }
}
