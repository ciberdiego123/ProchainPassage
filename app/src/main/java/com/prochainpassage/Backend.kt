package com.prochainpassage

import android.content.Context
import com.prochainpassage.data.DepartureSource
import com.prochainpassage.data.Prefs
import com.prochainpassage.data.PrimSource
import com.prochainpassage.data.SampleSource
import com.prochainpassage.data.Stations

/** Shared by the app and the widget, so both use the same short-lived cache of PRIM responses. */
object Backend {
    val source: DepartureSource by lazy {
        if (BuildConfig.PRIM_API_KEY.isEmpty()) SampleSource()
        else PrimSource(BuildConfig.PRIM_BASE_URL, BuildConfig.PRIM_API_KEY)
    }

    // Sample favourites hold invented destinations, so they must not carry over to live data.
    fun prefs(context: Context) = Prefs(context.applicationContext, if (source.isSample) "sample" else "live")

    private var loaded: Stations? = null

    /** Slow the first time: call it off the main thread. */
    @Synchronized
    fun stations(context: Context): Stations = loaded ?: Stations.parse(
        context.applicationContext.assets.open("stations.json").bufferedReader().use { it.readText() }
    ).also { loaded = it }
}
