package com.example.gpstracker.data.telematics

import android.content.Context
import android.location.Address
import android.location.Geocoder
import android.os.Build
import com.example.gpstracker.domain.geo.GeoMath
import com.example.gpstracker.domain.map.MapLookup
import com.example.gpstracker.model.geo.LatLon
import com.example.gpstracker.model.map.RoadInfo
import com.example.gpstracker.tracing.Tracing
import com.example.gpstracker.ui.model.CarSource
import java.io.IOException
import java.util.Locale
import kotlin.coroutines.resume
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

/** Asks for the name of a place. Returns null when it has none or cannot be reached. */
fun interface PlaceNamer {
    suspend fun nameAt(latitude: Double, longitude: Double): String?
}

/**
 * Names of the places the phone has been, for trip start and end ("Savanorių pr. → Akropolis").
 *
 * The driving rules ask for a name at once, without waiting for the network, so names are looked
 * up ahead: [prefetch] gets every position and asks for a new name every [stepM] metres, in the
 * background. [nameNear] then answers from what is already known.
 */
class PlaceCache(
    private val namer: PlaceNamer,
    private val scope: CoroutineScope,
    private val stepM: Double = STEP_M,
    private val reachM: Double = REACH_M,
) {
    private val lock = Any()
    private val known = ArrayDeque<Pair<LatLon, String>>()
    private var lastAsked: LatLon? = null
    private var asking = false

    fun prefetch(latitude: Double, longitude: Double) {
        val here = LatLon(latitude, longitude)
        synchronized(lock) {
            val last = lastAsked
            if (asking || (last != null && GeoMath.distanceM(last, here) < stepM)) return
            asking = true
            lastAsked = here
        }
        scope.launch {
            val name = runCatching { namer.nameAt(latitude, longitude) }.getOrNull()
            synchronized(lock) {
                asking = false
                if (name != null) {
                    known.addLast(here to name)
                    if (known.size > MAX_KNOWN) known.removeFirst()
                }
            }
        }
    }

    /** The name of the closest known place within [reachM] metres, or null. */
    fun nameNear(latitude: Double, longitude: Double): String? = synchronized(lock) {
        val here = LatLon(latitude, longitude)
        known.map { (at, name) -> GeoMath.distanceM(at, here) to name }
            .filter { it.first <= reachM }
            .minByOrNull { it.first }
            ?.second
    }

    private companion object {
        const val STEP_M = 150.0
        const val REACH_M = 400.0
        const val MAX_KNOWN = 200
    }
}

/**
 * Street names from the phone's address lookup (the Android geocoder). It needs the internet;
 * offline, trips are named "Unknown place".
 */
class GeocoderPlaceNamer(context: Context) : PlaceNamer {
    private val tracer = Tracing.tracer("app")
    private val geocoder = if (Geocoder.isPresent()) Geocoder(context, Locale.getDefault()) else null

    override suspend fun nameAt(latitude: Double, longitude: Double): String? {
        val geocoder = geocoder ?: return null
        val address = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            suspendCancellableCoroutine { done ->
                geocoder.getFromLocation(
                    latitude,
                    longitude,
                    1,
                    object : Geocoder.GeocodeListener {
                        override fun onGeocode(addresses: MutableList<Address>) = done.resume(addresses.firstOrNull())

                        override fun onError(errorMessage: String?) = done.resume(null)
                    },
                )
            }
        } else {
            withContext(Dispatchers.IO) { legacyLookup(geocoder, latitude, longitude) }
        }
        if (address == null) tracer.debug("no place name for this position")
        return address?.let { it.thoroughfare ?: it.subLocality ?: it.locality }
    }

    @Suppress("DEPRECATION") // the only way before Android 13; runs on a background thread
    private fun legacyLookup(geocoder: Geocoder, latitude: Double, longitude: Double): Address? = try {
        geocoder.getFromLocation(latitude, longitude, 1)?.firstOrNull()
    } catch (e: IOException) {
        tracer.debug("place name lookup failed", "error" to e.javaClass.simpleName)
        null
    }
}

/**
 * Map knowledge for the phone on real roads: place names from [places]; speed limits are not
 * known yet, so speeding is not scored.
 */
class PhoneMapLookup(private val places: PlaceCache) : MapLookup {
    override fun roadAt(latitude: Double, longitude: Double): RoadInfo? = null

    override fun placeName(latitude: Double, longitude: Double): String? = places.nameNear(latitude, longitude)
}

/** The map of whichever source is in use: the demo roads for the demo car, real places for the phone. */
class SourceMapLookup(
    private val source: () -> CarSource,
    private val demoCar: MapLookup,
    private val phone: MapLookup,
) : MapLookup {
    private fun current() = if (source() == CarSource.Phone) phone else demoCar

    override fun roadAt(latitude: Double, longitude: Double): RoadInfo? = current().roadAt(latitude, longitude)

    override fun placeName(latitude: Double, longitude: Double): String? = current().placeName(latitude, longitude)
}
