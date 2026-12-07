package se.reseberattaren.data

import org.json.JSONObject
import java.util.Locale

/** En restaurang eller aktivitet från OpenStreetMap. */
data class Poi(val name: String, val kind: String?, val score: Int, val distanceKm: Double? = null)

/**
 * Restauranger och aktiviteter via OpenStreetMaps Overpass-API (gratis, ingen nyckel).
 * OpenStreetMap har inga betyg, så "populär" uppskattas: platser som har en egen
 * Wikipedia/Wikidata-artikel kommer först, därefter platser med utförlig information
 * (webbplats, öppettider, köksstil …), vilket brukar betyda att de är välkända.
 */
object OpenStreetMap {
    private const val ENDPOINT = "https://overpass-api.de/api/interpreter"

    private val cuisines = mapOf(
        "italian" to "italiensk mat", "pizza" to "pizza", "swedish" to "svensk husmanskost",
        "regional" to "lokal mat", "asian" to "asiatisk mat", "chinese" to "kinesisk mat",
        "thai" to "thailändsk mat", "japanese" to "japansk mat", "sushi" to "sushi",
        "indian" to "indisk mat", "burger" to "hamburgare", "steak_house" to "kött och grill",
        "seafood" to "fisk och skaldjur", "fish" to "fisk", "mexican" to "mexikansk mat",
        "greek" to "grekisk mat", "french" to "fransk mat", "lebanese" to "libanesisk mat",
        "turkish" to "turkisk mat", "vietnamese" to "vietnamesisk mat", "korean" to "koreansk mat",
        "vegetarian" to "vegetarisk mat", "vegan" to "vegansk mat", "international" to "internationell mat",
        "kebab" to "kebab", "nepalese" to "nepalesisk mat", "american" to "amerikansk mat",
        "mediterranean" to "medelhavsmat", "spanish" to "spansk mat", "tapas" to "tapas",
    )

    private val activityKinds = mapOf(
        "attraction" to "sevärdhet", "museum" to "museum", "theme_park" to "nöjespark",
        "zoo" to "djurpark", "aquarium" to "akvarium", "gallery" to "konstgalleri",
        "water_park" to "badland", "golf_course" to "golfbana", "nature_reserve" to "naturreservat",
        "beach_resort" to "badplats", "ice_rink" to "ishall", "swimming_area" to "badplats",
        "camp_site" to "camping", "viewpoint" to "utsiktsplats", "ski" to "skidbacke",
    )

    private suspend fun query(ql: String): List<JSONObject> {
        val json = Http.getJson("$ENDPOINT?data=" + Http.enc(ql))
        val arr = json.getJSONArray("elements")
        return (0 until arr.length()).map { arr.getJSONObject(it) }
    }

    private fun score(tags: JSONObject): Int {
        var s = tags.length()
        if (tags.has("wikidata") || tags.has("wikipedia")) s += 50
        if (tags.has("website") || tags.has("contact:website")) s += 5
        if (tags.has("opening_hours")) s += 3
        if (tags.has("stars")) s += 10
        return s
    }

    private fun distKm(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val r = 6371.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val h = Math.sin(dLat / 2) * Math.sin(dLat / 2) +
            Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2)) * Math.sin(dLon / 2) * Math.sin(dLon / 2)
        return 2 * r * Math.atan2(Math.sqrt(h), Math.sqrt(1 - h))
    }

    suspend fun restaurants(lat: Double, lon: Double, radiusM: Int = 2500, limit: Int = 5): List<Poi> {
        val ll = String.format(Locale.US, "%.5f,%.5f", lat, lon)
        val ql = """
            [out:json][timeout:20];
            nwr(around:$radiusM,$ll)["amenity"="restaurant"]["name"];
            out tags 80;
        """.trimIndent()
        return query(ql).mapNotNull { el ->
            val tags = el.optJSONObject("tags") ?: return@mapNotNull null
            val name = tags.optString("name").takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val cuisine = tags.optString("cuisine").split(';').firstOrNull()?.trim()?.let { cuisines[it] }
            Poi(name, cuisine, score(tags))
        }.distinctBy { it.name }.sortedByDescending { it.score }.take(limit)
    }

    /**
     * Aktiviteter. Allt inom [radiusM] tas med, och dessutom kända besöksmål
     * (med egen Wikipedia/Wikidata-sida) inom det större [wideRadiusM], så att
     * t.ex. en populär djurpark i staden nämns även när man kör förbi på motorvägen.
     */
    suspend fun activities(
        lat: Double, lon: Double, radiusM: Int = 10_000, wideRadiusM: Int = radiusM, limit: Int = 5,
    ): List<Poi> {
        val ll = String.format(Locale.US, "%.5f,%.5f", lat, lon)
        val tourism = "[\"tourism\"~\"^(attraction|museum|theme_park|zoo|aquarium|gallery|camp_site)$\"]"
        val leisure = "[\"leisure\"~\"^(water_park|golf_course|nature_reserve|beach_resort|ice_rink|swimming_area)$\"]"
        val wide = if (wideRadiusM > radiusM) """
              nwr(around:$wideRadiusM,$ll)$tourism["name"]["wikidata"];
              nwr(around:$wideRadiusM,$ll)$leisure["name"]["wikidata"];
        """ else ""
        val ql = """
            [out:json][timeout:25];
            (
              nwr(around:$radiusM,$ll)$tourism["name"];
              nwr(around:$radiusM,$ll)$leisure["name"];
              nwr(around:$radiusM,$ll)["landuse"="winter_sports"]["name"];
              $wide
            );
            out tags center 200;
        """.trimIndent()
        return query(ql).mapNotNull { el ->
            val tags = el.optJSONObject("tags") ?: return@mapNotNull null
            val name = tags.optString("name").takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val type = tags.optString("tourism").ifBlank { tags.optString("leisure") }
                .ifBlank { if (tags.optString("landuse") == "winter_sports") "ski" else "" }
            val pLat = el.optDouble("lat").takeIf { !it.isNaN() } ?: el.optJSONObject("center")?.optDouble("lat")
            val pLon = el.optDouble("lon").takeIf { !it.isNaN() } ?: el.optJSONObject("center")?.optDouble("lon")
            val dist = if (pLat != null && pLon != null) distKm(lat, lon, pLat, pLon) else null
            Poi(name, activityKinds[type], score(tags), dist)
        }.distinctBy { it.name }.sortedByDescending { it.score }.take(limit)
    }
}
