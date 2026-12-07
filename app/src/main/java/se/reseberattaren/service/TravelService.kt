package se.reseberattaren.service

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import se.reseberattaren.GpsInfo
import se.reseberattaren.R
import se.reseberattaren.ReseApp
import se.reseberattaren.Settings
import se.reseberattaren.TravelState
import se.reseberattaren.data.Place
import se.reseberattaren.data.RoutePlanner
import se.reseberattaren.data.StoryBuilder
import se.reseberattaren.data.Topic
import se.reseberattaren.data.Wikidata
import se.reseberattaren.ui.MainActivity
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Förgrundstjänst som följer telefonens GPS under resan och automatiskt
 * berättar om orterna man passerar. Ingen rutt behöver anges i förväg:
 * tjänsten tittar hela tiden runt (och lite framför) den aktuella positionen.
 */
class TravelService : Service(), LocationListener {

    companion object {
        private const val CHANNEL_ID = "travel"
        private const val NOTIFICATION_ID = 1
        const val ACTION_STOP = "se.reseberattaren.STOP"
        const val ACTION_NARRATE_NOW = "se.reseberattaren.NARRATE_NOW"

        /** Minsta förflyttning mellan två sökningar efter nya orter. */
        private const val CHECK_DISTANCE_M = 800f
        private const val CHECK_INTERVAL_MS = 60_000L

        fun start(context: Context) {
            context.startForegroundService(Intent(context, TravelService::class.java))
        }

        fun stop(context: Context) {
            context.startService(Intent(context, TravelService::class.java).setAction(ACTION_STOP))
        }

        fun narrateNow(context: Context) {
            context.startService(Intent(context, TravelService::class.java).setAction(ACTION_NARRATE_NOW))
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var locationManager: LocationManager
    private val narrator get() = (application as ReseApp).narrator

    private var lastLocation: Location? = null
    private var lastCheckLocation: Location? = null
    private var lastCheckTime = 0L
    private var lookupJob: Job? = null
    private var gpsFixTime = 0L

    /** Stora städer som redan berättats om; deras förorter och stadsdelar hoppas över. */
    private val visitedCities = mutableListOf<Place>()

    /** Hur långt ut från centrum en stad räknas, beroende på storlek (6–22 km). */
    private fun cityRadiusKm(pop: Long?): Double = max(6.0, min(22.0, 4.0 + (pop ?: 0L) / 50_000.0))

    private fun insideVisitedCity(p: Place): Boolean {
        if (p.lat == null || p.lon == null) return false
        return visitedCities.any { c ->
            if (c.id == p.id || c.lat == null || c.lon == null) return@any false
            val res = FloatArray(1)
            Location.distanceBetween(p.lat, p.lon, c.lat, c.lon, res)
            res[0] / 1000.0 < cityRadiusKm(c.population) && (p.population ?: 0L) < (c.population ?: 0L) / 10
        }
    }

    /** Orter som redan berättats om under den här resan. */
    private val visited = mutableSetOf<String>()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        locationManager = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopTrip()
                return START_NOT_STICKY
            }
            ACTION_NARRATE_NOW -> {
                if (TravelState.state.value.running) {
                    lastLocation?.let { checkForPlace(it, force = true) }
                        ?: TravelState.setStatus("Väntar på GPS-position…")
                    return START_STICKY
                }
            }
        }
        if (!TravelState.state.value.running) startTrip()
        return START_STICKY
    }

    @SuppressLint("MissingPermission")
    private fun startTrip() {
        ServiceCompat.startForeground(
            this, NOTIFICATION_ID, buildNotification("Följer din resa via GPS…"),
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0,
        )
        visited.clear()
        visitedCities.clear()
        StoryBuilder.travelMemory.last = null
        TravelState.setRunning(true)
        TravelState.setStatus("Väntar på GPS-position…")
        try {
            // GPS är huvudkällan. Nätverksposition används bara tills GPS har fått fix.
            if (locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                locationManager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 3_000L, 25f, this, Looper.getMainLooper())
            } else {
                TravelState.setStatus("GPS är avstängd. Slå på Plats i telefonens inställningar.")
            }
            if (locationManager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                locationManager.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 10_000L, 100f, this, Looper.getMainLooper())
            }
            locationManager.getLastKnownLocation(LocationManager.GPS_PROVIDER)?.let { onLocationChanged(it) }
        } catch (e: SecurityException) {
            TravelState.setStatus("Appen saknar behörighet till platsen.")
            stopTrip()
        }
    }

    private fun stopTrip() {
        locationManager.removeUpdates(this)
        lookupJob?.cancel()
        narrator.stop()
        TravelState.setRunning(false)
        TravelState.setStatus("Resan är avslutad.")
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        locationManager.removeUpdates(this)
        scope.cancel()
        TravelState.setRunning(false)
        super.onDestroy()
    }

    override fun onLocationChanged(location: Location) {
        val now = SystemClock.elapsedRealtime()
        if (location.provider == LocationManager.GPS_PROVIDER) {
            gpsFixTime = now
        } else if (now - gpsFixTime < 30_000) {
            return // Vi har färsk GPS, ignorera grövre nätverksposition.
        }
        lastLocation = location
        TravelState.setGps(
            GpsInfo(
                lat = location.latitude,
                lon = location.longitude,
                speedKmh = if (location.hasSpeed()) location.speed * 3.6f else 0f,
                accuracyM = location.accuracy,
                provider = location.provider ?: "?",
            )
        )
        checkForPlace(location, force = false)
    }

    @Deprecated("Deprecated in Java")
    override fun onStatusChanged(provider: String?, status: Int, extras: android.os.Bundle?) {}
    override fun onProviderEnabled(provider: String) {}
    override fun onProviderDisabled(provider: String) {
        if (provider == LocationManager.GPS_PROVIDER) TravelState.setStatus("GPS:en stängdes av.")
    }

    private fun checkForPlace(location: Location, force: Boolean) {
        if (lookupJob?.isActive == true) return
        if (!force) {
            // Vänta tills föregående berättelse är uppläst innan nästa ort tas.
            if (narrator.isSpeaking) return
            val prev = lastCheckLocation
            val moved = prev?.distanceTo(location) ?: Float.MAX_VALUE
            val elapsed = SystemClock.elapsedRealtime() - lastCheckTime
            if (prev != null && moved < CHECK_DISTANCE_M && !(elapsed > CHECK_INTERVAL_MS && moved > 150f)) return
        }
        lastCheckLocation = location
        lastCheckTime = SystemClock.elapsedRealtime()

        lookupJob = scope.launch {
            try {
                val speedMs = if (location.hasSpeed()) location.speed else 0f
                // Titta lite framåt i färdriktningen: ungefär dit man är om en minut.
                val (lat, lon) = if (location.hasBearing() && speedMs > 3f) {
                    project(location.latitude, location.longitude, location.bearing.toDouble(), min(speedMs * 45.0, 1500.0))
                } else location.latitude to location.longitude
                // Sök brett: börja med 5–15 km beroende på fart och vidga till 30 km vid behov.
                val baseKm = max(5.0, min(15.0, 5.0 + speedMs * 3.6 / 10.0))
                val radii = listOf(baseKm, baseKm * 2, 30.0).map { min(it, 30.0) }.distinct()
                TravelState.setStatus("Letar efter orter i närheten…")
                var place: Place? = null
                var found: List<Place> = emptyList()
                // Är vi vid en stor stad? Berätta då om staden i sin helhet i stället
                // för om stadsdelen eller förorten vi råkar passera.
                val cities = try {
                    Wikidata.bigCities(location.latitude, location.longitude)
                } catch (e: Exception) { emptyList() }
                place = cities.firstOrNull { c ->
                    (force || c.id !in visited) && (c.distanceKm ?: 99.0) <= cityRadiusKm(c.population)
                }
                if (place != null) visitedCities += place
                for (r in radii) {
                    if (place != null) break
                    found = try {
                        Wikidata.nearbyPlaces(lat, lon, r, limit = 25)
                    } catch (e: Exception) {
                        // Utan nät: använd orter från en planerad rutt om sådana finns.
                        nearbyFromRoute(location) ?: throw e
                    }
                    place = pick(found, force)
                    if (place != null) break
                }
                // Inga nya orter? Berätta om en sevärdhet i närheten i stället.
                val sights = if (place == null || force) {
                    try { Wikidata.nearbySights(lat, lon, baseKm * 2) } catch (e: Exception) { emptyList() }
                } else emptyList()
                if (place == null && Topic.SEVARDHETER in Settings.current.topics) {
                    place = sights.firstOrNull { it.id !in visited }
                }
                TravelState.setNearby(withDistance(location, found + sights))
                if (place == null) {
                    TravelState.setStatus("Inget nytt inom 30 km just nu. Fortsätter att lyssna på GPS:en.")
                    return@launch
                }
                visited += place.id
                TravelState.setStatus("Hämtar fakta om ${place.name}…")
                updateNotification("Berättar om ${place.name}")
                val settings = Settings.current
                // Använd förhämtad berättelse från planerad rutt om den finns.
                val story = RoutePlanner.cachedStory(place.id)?.copy(place = place, createdAt = System.currentTimeMillis())
                    ?: StoryBuilder.build(place, settings)
                TravelState.addStory(story)
                TravelState.setStatus("Berättar om ${place.name}.")
                narrator.speak(story.fullText)
            } catch (e: Exception) {
                TravelState.setStatus("Kunde inte hämta information (${e.message ?: "nätverksfel"}). Försöker igen strax.")
                // Tillåt nytt försök snart.
                lastCheckTime = 0L
                lastCheckLocation = null
            }
        }
    }

    /** Räknar om avståndet från där man faktiskt är och sorterar närmast först. */
    private fun withDistance(location: Location, places: List<Place>): List<Place> =
        places.distinctBy { it.id }.map { p ->
            if (p.lat == null || p.lon == null) return@map p
            val res = FloatArray(1)
            Location.distanceBetween(location.latitude, location.longitude, p.lat, p.lon, res)
            p.copy(distanceKm = res[0] / 1000.0)
        }.sortedBy { it.distanceKm ?: Double.MAX_VALUE }

    private fun nearbyFromRoute(location: Location): List<Place>? {
        val places = RoutePlanner.route.value?.places ?: return null
        return places.mapNotNull { p ->
            if (p.lat == null || p.lon == null) return@mapNotNull null
            val res = FloatArray(1)
            Location.distanceBetween(location.latitude, location.longitude, p.lat, p.lon, res)
            val km = res[0] / 1000.0
            if (km <= 4.0) p.copy(distanceKm = km) else null
        }.sortedBy { it.distanceKm }
    }

    /** Väljer den ort som ligger närmast men väger in storleken så att småorter inte tar över. */
    private fun pick(candidates: List<Place>, force: Boolean): Place? {
        val small = Settings.current.includeSmallPlaces
        return candidates
            .filter { force || it.id !in visited }
            .filter { !it.isSight }
            .filter { force || !insideVisitedCity(it) }
            .filter { small || (it.population ?: 0L) >= 1000L }
            .minByOrNull { p ->
                val d = p.distanceKm ?: 0.0
                d / (1.0 + ln(1.0 + (p.population ?: 50L).toDouble()) / 4.0)
            }
    }

    private fun project(lat: Double, lon: Double, bearingDeg: Double, distanceM: Double): Pair<Double, Double> {
        val r = 6_371_000.0
        val b = Math.toRadians(bearingDeg)
        val dLat = distanceM * cos(b) / r
        val dLon = distanceM * sin(b) / (r * cos(Math.toRadians(lat)))
        return (lat + Math.toDegrees(dLat)) to (lon + Math.toDegrees(dLon))
    }

    private fun createChannel() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Pågående resa", NotificationManager.IMPORTANCE_LOW)
        )
    }

    private fun buildNotification(text: String): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, TravelService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_pin)
            .setContentTitle("Reseberättaren")
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(0, "Avsluta resan", stop)
            .build()
    }

    private fun updateNotification(text: String) {
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, buildNotification(text))
    }
}
