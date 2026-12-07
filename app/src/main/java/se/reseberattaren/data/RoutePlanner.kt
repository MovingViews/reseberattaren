package se.reseberattaren.data

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.Locale
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

data class PlannedRoute(
    val from: Place,
    val to: Place,
    val distanceKm: Double,
    val durationMin: Double,
    val places: List<Place> = emptyList(),   // orter längs vägen i körordning
    val progress: Float = 0f,                // 0..1 medan orterna letas fram
    val done: Boolean = false,
)

/**
 * Valfri planerad resrutt. Appen fungerar utan rutt (följer GPS:en), men med
 * en rutt kan man se orterna längs vägen i förväg, och berättelserna hämtas
 * i förväg så att de finns även där mobiltäckningen är dålig.
 */
object RoutePlanner {
    private val _route = MutableStateFlow<PlannedRoute?>(null)
    val route: StateFlow<PlannedRoute?> = _route.asStateFlow()

    /** Förhämtade berättelser, per Wikidata-id. */
    private val storyCache = mutableMapOf<String, Story>()

    fun cachedStory(placeId: String): Story? = synchronized(storyCache) { storyCache[placeId] }

    fun clear() {
        _route.value = null
        synchronized(storyCache) { storyCache.clear() }
    }

    suspend fun plan(fromName: String, toName: String) {
        clear()
        val from = Wikidata.searchPlace(fromName) ?: throw IllegalArgumentException("Hittade inte orten \"$fromName\".")
        val to = Wikidata.searchPlace(toName) ?: throw IllegalArgumentException("Hittade inte orten \"$toName\".")
        if (from.lat == null || from.lon == null || to.lat == null || to.lon == null) {
            throw IllegalArgumentException("Orterna saknar koordinater.")
        }

        // Vägrutt från OSRM (OpenStreetMap-data).
        val url = String.format(
            Locale.US,
            "https://router.project-osrm.org/route/v1/driving/%.5f,%.5f;%.5f,%.5f?overview=full&geometries=geojson",
            from.lon, from.lat, to.lon, to.lat,
        )
        val json = Http.getJson(url)
        val r = json.getJSONArray("routes").getJSONObject(0)
        val coords = r.getJSONObject("geometry").getJSONArray("coordinates")
        val points = (0 until coords.length()).map {
            val c = coords.getJSONArray(it)
            c.getDouble(1) to c.getDouble(0)
        }
        _route.value = PlannedRoute(from, to, r.getDouble("distance") / 1000.0, r.getDouble("duration") / 60.0)

        // Ta en punkt ungefär var 4:e km och leta orter runt den.
        val samples = mutableListOf(points.first())
        var acc = 0.0
        for (i in 1 until points.size) {
            acc += distKm(points[i - 1], points[i])
            if (acc >= 4.0) { samples += points[i]; acc = 0.0 }
        }
        if (samples.last() != points.last()) samples += points.last()

        val found = LinkedHashMap<String, Place>()
        samples.forEachIndexed { i, (lat, lon) ->
            val near = try { Wikidata.nearbyPlaces(lat, lon, 2.5, limit = 4) } catch (e: Exception) { emptyList() }
            near.forEach { p -> if (p.id !in found) found[p.id] = p.copy(distanceKm = null) }
            _route.update { it?.copy(places = found.values.toList(), progress = (i + 1f) / samples.size) }
            delay(150) // var snäll mot Wikidata
        }
        _route.update { it?.copy(done = true) }

        // Förhämta berättelser i körordning, med eget minne för kommun/län.
        val memory = StoryBuilder.RegionMemory()
        for (p in found.values) {
            if (_route.value == null) return
            val story = try { StoryBuilder.build(p, memory = memory) } catch (e: Exception) { null }
            if (story != null) synchronized(storyCache) { storyCache[p.id] = story }
        }
    }

    private fun distKm(a: Pair<Double, Double>, b: Pair<Double, Double>): Double {
        val r = 6371.0
        val dLat = Math.toRadians(b.first - a.first)
        val dLon = Math.toRadians(b.second - a.second)
        val h = sin(dLat / 2) * sin(dLat / 2) +
            cos(Math.toRadians(a.first)) * cos(Math.toRadians(b.first)) * sin(dLon / 2) * sin(dLon / 2)
        return 2 * r * atan2(sqrt(h), sqrt(1 - h))
    }
}
