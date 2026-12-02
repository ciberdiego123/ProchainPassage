package com.prochainpassage

import android.Manifest
import android.annotation.SuppressLint
import android.app.Application
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.prochainpassage.data.Departure
import com.prochainpassage.data.Favourite
import com.prochainpassage.data.PrimException
import com.prochainpassage.data.Station
import com.prochainpassage.data.StationLine
import com.prochainpassage.data.Stations
import com.prochainpassage.data.WALK_MARGIN
import com.prochainpassage.data.walkEstimate
import com.prochainpassage.widget.FavouritesWidget
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.time.Instant

sealed interface Screen {
    data object Home : Screen
    data class Lines(val station: Station) : Screen
    data class Board(val station: Station, val stop: StationLine, val fromHome: Boolean) : Screen
}

enum class LoadError { KEY, QUOTA, HTTP, NETWORK, DATA }

data class BoardState(
    val departures: List<Departure> = emptyList(),
    val updated: Instant? = null,
    val error: LoadError? = null,
    val httpCode: Int = 0,
    /** Every destination seen since the board opened, so the filter stays stable between refreshes. */
    val destinations: Set<String> = emptySet(),
    /** Empty means all directions. */
    val selected: Set<String> = emptySet(),
)

private const val MAX_WALK = 60

sealed interface Walk {
    data object NoPermission : Walk
    data object Locating : Walk
    data object Unavailable : Walk

    /** Typically when only approximate location is allowed. */
    data class Imprecise(val accuracy: Int) : Walk
    data class TooFar(val metres: Int) : Walk

    /** [minutes] includes the margin. */
    data class Known(val minutes: Int, val metres: Int) : Walk
}

class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val source = Backend.source
    val isSample get() = source.isSample

    private val prefs = Backend.prefs(app)

    /** Board asked for by the widget before the station list was ready. */
    private var pending: Pair<String, String>? = null

    var stations by mutableStateOf<Stations?>(null); private set
    var screen by mutableStateOf<Screen>(Screen.Home); private set
    var query by mutableStateOf("")
    var favourites by mutableStateOf(prefs.favourites); private set
    var nearby by mutableStateOf<List<Pair<Station, Int>>>(emptyList()); private set
    var locationFailed by mutableStateOf(false); private set
    var nothingNearby by mutableStateOf(false); private set
    var board by mutableStateOf(BoardState()); private set

    /** Last usable position, refreshed while the app is on screen. */
    private var position by mutableStateOf<Location?>(null)
    private var positionAt = Instant.EPOCH

    /** Why there is no usable position. */
    private var noPosition by mutableStateOf<Walk>(Walk.Locating)

    init {
        viewModelScope.launch {
            stations = withContext(Dispatchers.IO) { Backend.stations(app) }
            pending?.let { (station, line) -> openFavourite(station, line) }
        }
    }

    fun openFavourite(stationId: String, lineId: String) {
        val all = stations
        pending = if (all == null) stationId to lineId else null
        val station = all?.find(stationId) ?: return
        val stop = station.lines.find { it.line.id == lineId } ?: return
        val favourite = favourites.find { it.stationId == stationId && it.lineId == lineId }
        openBoard(station, stop, favourite?.destinations.orEmpty(), fromHome = true)
    }

    fun openStation(station: Station) {
        screen = Screen.Lines(station)
    }

    fun openBoard(station: Station, stop: StationLine, selected: Set<String> = emptySet(), fromHome: Boolean = false) {
        board = BoardState(selected = selected, destinations = selected)
        screen = Screen.Board(station, stop, fromHome)
    }

    fun back() {
        val s = screen
        screen = if (s is Screen.Board && !s.fromHome) Screen.Lines(s.station) else Screen.Home
    }

    /** Runs only while the board is visible, to spare the API quota. */
    suspend fun poll(stop: StationLine) {
        while (true) {
            refresh(stop)
            if (board.error == LoadError.QUOTA || board.error == LoadError.KEY) return
            delay(60_000) // the default PRIM quota is 1,000 requests a day
        }
    }

    private suspend fun refresh(stop: StationLine) {
        try {
            val found = source.departures(stop)
            board = board.copy(
                departures = found, updated = Instant.now(), error = null,
                destinations = board.destinations + found.map { it.destination },
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: PrimException) {
            val error = when (e.code) {
                401, 403 -> LoadError.KEY
                429 -> LoadError.QUOTA
                else -> LoadError.HTTP
            }
            board = board.copy(error = error, httpCode = e.code)
        } catch (_: IOException) {
            board = board.copy(error = LoadError.NETWORK)
        } catch (_: Exception) {
            board = board.copy(error = LoadError.DATA)
        }
    }

    fun toggleDestination(name: String?) {
        val selected = when (name) {
            null -> emptySet()
            in board.selected -> board.selected - name
            else -> board.selected + name
        }
        board = board.copy(selected = selected)
        val s = screen as? Screen.Board ?: return
        if (isFavourite(s)) saveFavourites(favourites.map { if (it.matches(s)) it.copy(destinations = selected) else it })
    }

    fun walkTo(station: Station): Walk {
        val p = position ?: return noPosition
        val metres = Stations.metres(p.latitude, p.longitude, station.lat, station.lon)
        val minutes = walkEstimate(metres) + WALK_MARGIN
        return if (minutes > MAX_WALK) Walk.TooFar(metres) else Walk.Known(minutes, metres)
    }

    /** Runs while the app is on screen. */
    suspend fun followLocation() {
        while (true) {
            updateLocation()
            delay(if (position == null) 15_000 else 60_000)
        }
    }

    private fun updateLocation() {
        val allowed = listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION).any {
            ContextCompat.checkSelfPermission(getApplication(), it) == PackageManager.PERMISSION_GRANTED
        }
        if (allowed) {
            if (noPosition == Walk.NoPermission) noPosition = Walk.Locating
            currentLocation(::onPosition)
        } else {
            position = null
            noPosition = Walk.NoPermission
        }
    }

    private fun onPosition(location: Location?) {
        if (location != null && location.hasAccuracy() && location.accuracy <= 300) {
            position = location
            positionAt = Instant.now()
            if (saveWalks()) FavouritesWidget.walkChanged(getApplication())
            return
        }
        noPosition = if (location == null) Walk.Unavailable else Walk.Imprecise(location.accuracy.toInt())
        // One bad reading is not a reason to drop a recent good one.
        if (positionAt < Instant.now().minusSeconds(300)) position = null
    }

    /** Stores the walk to each favourite for the widget, which can't read the location. True if any changed. */
    private fun saveWalks(): Boolean {
        val all = stations
        if (position == null || all == null) return false
        var changed = false
        favourites.map { it.stationId }.distinct().forEach { id ->
            val minutes = all.find(id)?.let { walkTo(it) as? Walk.Known }?.minutes
            if (minutes != prefs.walk(id)) {
                prefs.setWalk(id, minutes)
                changed = true
            }
        }
        return changed
    }

    fun isFavourite(s: Screen.Board) = favourites.any { it.matches(s) }

    fun toggleFavourite(s: Screen.Board) = saveFavourites(
        if (isFavourite(s)) favourites.filterNot { it.matches(s) }
        else favourites + Favourite(s.station.id, s.stop.line.id, board.selected)
    )

    private fun Favourite.matches(s: Screen.Board) = stationId == s.station.id && lineId == s.stop.line.id

    private fun saveFavourites(list: List<Favourite>) {
        favourites = list
        prefs.favourites = list
        saveWalks()
        FavouritesWidget.favouritesChanged(getApplication())
    }

    /** Call only once location permission has been granted. */
    fun locate() = currentLocation(::onLocation)

    @SuppressLint("MissingPermission")
    private fun currentLocation(onResult: (Location?) -> Unit) {
        val app = getApplication<Application>()
        val manager = app.getSystemService(LocationManager::class.java)
        val provider = listOfNotNull(
            if (Build.VERSION.SDK_INT >= 31) LocationManager.FUSED_PROVIDER else null,
            LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER,
        )
            .firstOrNull { runCatching { manager.isProviderEnabled(it) }.getOrDefault(false) }
        if (provider == null) return onResult(null)
        try {
            LocationManagerCompat.getCurrentLocation(
                manager, provider, null as android.os.CancellationSignal?, ContextCompat.getMainExecutor(app), onResult,
            )
        } catch (_: SecurityException) { // GPS provider needs the precise permission on older Android versions
            onResult(null)
        }
    }

    fun onLocation(location: Location?) {
        locationFailed = location == null
        nearby = location?.let { stations?.nearest(it.latitude, it.longitude) }.orEmpty()
        nothingNearby = location != null && nearby.isEmpty()
    }
}
