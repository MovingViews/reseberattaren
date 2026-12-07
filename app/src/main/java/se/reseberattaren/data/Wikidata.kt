package se.reseberattaren.data

import org.json.JSONObject
import java.util.Locale

/** Frågor mot Wikidatas SPARQL-tjänst. */
object Wikidata {
    private const val ENDPOINT = "https://query.wikidata.org/sparql"
    private const val SV_WIKI = "<https://sv.wikipedia.org/>"

    private suspend fun sparql(query: String): List<Map<String, String>> {
        val json = Http.getJson(
            "$ENDPOINT?format=json&query=" + Http.enc(query),
            accept = "application/sparql-results+json",
        )
        val bindings = json.getJSONObject("results").getJSONArray("bindings")
        return (0 until bindings.length()).map { i ->
            val b: JSONObject = bindings.getJSONObject(i)
            b.keys().asSequence().associateWith { k -> b.getJSONObject(k).getString("value") }
        }
    }

    /** Typer av orter: bebyggelse, stad, tätort, småort, by m.m. */
    private const val SETTLEMENT_CLASSES =
        "wd:Q486972 wd:Q515 wd:Q3957 wd:Q532 wd:Q12813115 wd:Q14839548 wd:Q1549591 wd:Q5119 wd:Q5084 wd:Q1093829"

    /** Sådant som inte ska räknas som sevärdheter (orter, kommuner, län, socknar, vägar m.m.). */
    private const val NOT_SIGHT_CLASSES = SETTLEMENT_CLASSES +
        " wd:Q127448 wd:Q200547 wd:Q1523821 wd:Q34442 wd:Q79007 wd:Q10354598 wd:Q193556 wd:Q123705 wd:Q55488"

    private fun qid(uri: String) = uri.substringAfterLast('/')

    private fun titleFromArticleUrl(url: String?): String? =
        url?.substringAfter("/wiki/")
            ?.let { java.net.URLDecoder.decode(it, "UTF-8") }
            ?.replace('_', ' ')

    private fun parsePoint(wkt: String?): Pair<Double, Double>? {
        // "Point(18.06 59.33)" -> (lat, lon)
        val m = wkt?.let { Regex("""Point\(([-\d.eE]+) ([-\d.eE]+)\)""").find(it) } ?: return null
        return m.groupValues[2].toDouble() to m.groupValues[1].toDouble()
    }

    /**
     * Orter (human settlement, Q486972) inom [radiusKm] från punkten,
     * som har en artikel på svenska Wikipedia.
     */
    suspend fun nearbyPlaces(lat: Double, lon: Double, radiusKm: Double, limit: Int = 15): List<Place> {
        val q = """
            SELECT ?place ?placeLabel ?loc ?dist ?pop ?article WHERE {
              SERVICE wikibase:around {
                ?place wdt:P625 ?loc .
                bd:serviceParam wikibase:center "Point(${fmt(lon)} ${fmt(lat)})"^^geo:wktLiteral ;
                                wikibase:radius "${fmt(radiusKm)}" ;
                                wikibase:distance ?dist .
              }
              VALUES ?cls { $SETTLEMENT_CLASSES }
              ?place wdt:P31 ?cls .
              ?article schema:about ?place ; schema:isPartOf $SV_WIKI .
              OPTIONAL { ?place wdt:P1082 ?pop . }
              SERVICE wikibase:label { bd:serviceParam wikibase:language "sv,en" . }
            } ORDER BY ?dist LIMIT ${limit * 3}
        """.trimIndent()
        return toPlaces(sparql(q)).take(limit)
    }

    /**
     * Sevärdheter och andra kända platser i närheten (slott, kyrkor, museer,
     * sjöar, slagfält, arenor …), de mest kända först.
     */
    suspend fun nearbySights(lat: Double, lon: Double, radiusKm: Double, limit: Int = 10): List<Place> {
        val q = """
            SELECT ?place ?placeLabel ?loc ?dist ?n ?article ?desc WHERE {
              SERVICE wikibase:around {
                ?place wdt:P625 ?loc .
                bd:serviceParam wikibase:center "Point(${fmt(lon)} ${fmt(lat)})"^^geo:wktLiteral ;
                                wikibase:radius "${fmt(radiusKm)}" ;
                                wikibase:distance ?dist .
              }
              ?place wikibase:sitelinks ?n .
              FILTER(?n >= 2)
              ?article schema:about ?place ; schema:isPartOf $SV_WIKI .
              FILTER NOT EXISTS { VALUES ?bad { $NOT_SIGHT_CLASSES } ?place wdt:P31 ?bad . }
              OPTIONAL { ?place schema:description ?desc . FILTER(LANG(?desc) = "sv") }
              SERVICE wikibase:label { bd:serviceParam wikibase:language "sv,en" . }
            } ORDER BY DESC(?n) LIMIT ${limit * 2}
        """.trimIndent()
        return sparql(q).groupBy { qid(it.getValue("place")) }.map { (id, g) ->
            val r = g.first()
            val point = parsePoint(r["loc"])
            Place(
                id = id,
                name = r["placeLabel"] ?: id,
                lat = point?.first,
                lon = point?.second,
                population = null,
                distanceKm = r["dist"]?.toDoubleOrNull(),
                articleTitle = titleFromArticleUrl(r["article"]),
                isSight = true,
                description = r["desc"],
            )
        }.filterNot { it.name.matches(Regex("Q\\d+")) }.take(limit)
    }

    /** Söker en ort på namn (för provläge hemifrån). */
    suspend fun searchPlace(name: String): Place? {
        val search = Http.getJson(
            "https://www.wikidata.org/w/api.php?action=wbsearchentities&format=json&type=item&limit=7" +
                "&language=sv&uselang=sv&search=" + Http.enc(name)
        ).getJSONArray("search")
        val ids = (0 until search.length()).map { search.getJSONObject(it).getString("id") }
        if (ids.isEmpty()) return null
        val q = """
            SELECT ?place ?placeLabel ?loc ?pop ?article WHERE {
              VALUES ?place { ${ids.joinToString(" ") { "wd:$it" }} }
              ?place wdt:P625 ?loc .
              ?article schema:about ?place ; schema:isPartOf $SV_WIKI .
              OPTIONAL { ?place wdt:P1082 ?pop . }
              SERVICE wikibase:label { bd:serviceParam wikibase:language "sv,en" . }
            }
        """.trimIndent()
        val places = toPlaces(sparql(q))
        // Behåll sökordningen från Wikidata (mest relevant först).
        return ids.firstNotNullOfOrNull { id -> places.firstOrNull { it.id == id } }
    }

    private fun toPlaces(rows: List<Map<String, String>>): List<Place> =
        rows.groupBy { qid(it.getValue("place")) }.map { (id, group) ->
            val r = group.first()
            val point = parsePoint(r["loc"])
            Place(
                id = id,
                name = r["placeLabel"] ?: id,
                lat = point?.first,
                lon = point?.second,
                population = group.mapNotNull { it["pop"]?.toDoubleOrNull()?.toLong() }.maxOrNull(),
                distanceKm = r["dist"]?.toDoubleOrNull(),
                articleTitle = titleFromArticleUrl(r["article"]),
            )
        }.sortedBy { it.distanceKm ?: 0.0 }

    /** Personer födda på orten, sorterade efter hur kända de är (antal språkversioner). */
    suspend fun peopleBornIn(placeId: String, limit: Int = 40): List<Person> {
        val q = """
            SELECT ?p ?pLabel ?desc ?n WHERE {
              ?p wdt:P19 wd:$placeId ; wikibase:sitelinks ?n .
              OPTIONAL { ?p schema:description ?desc . FILTER(LANG(?desc) = "sv") }
              SERVICE wikibase:label { bd:serviceParam wikibase:language "sv,en" . }
            } ORDER BY DESC(?n) LIMIT $limit
        """.trimIndent()
        return sparql(q).map {
            Person(qid(it.getValue("p")), it["pLabel"] ?: "", it["desc"], it["n"]?.toIntOrNull() ?: 0)
        }.filter { it.name.isNotBlank() && !it.name.matches(Regex("Q\\d+")) }
            .distinctBy { it.id }
    }

    /** Händelser (med datum) som ägt rum på orten. */
    suspend fun eventsAt(placeId: String, limit: Int = 25): List<Event> {
        val q = """
            SELECT ?e ?eLabel ?desc ?date ?n WHERE {
              { ?e wdt:P276 wd:$placeId . } UNION { ?e wdt:P131 wd:$placeId . ?e wdt:P585 ?d0 . }
              ?e wdt:P585|wdt:P580 ?date ; wikibase:sitelinks ?n .
              FILTER NOT EXISTS { ?e wdt:P31 wd:Q5 . }
              OPTIONAL { ?e schema:description ?desc . FILTER(LANG(?desc) = "sv") }
              SERVICE wikibase:label { bd:serviceParam wikibase:language "sv" . }
            } ORDER BY DESC(?n) LIMIT ${limit * 2}
        """.trimIndent()
        return sparql(q).map {
            Event(
                id = qid(it.getValue("e")),
                name = it["eLabel"] ?: "",
                description = it["desc"],
                year = it["date"]?.let { d -> Regex("""^(-?\d{1,4})""").find(d)?.value?.toIntOrNull() },
                sitelinks = it["n"]?.toIntOrNull() ?: 0,
            )
        }.filter { it.name.isNotBlank() && !it.name.matches(Regex("Q\\d+")) }
            .distinctBy { it.id }
            .take(limit)
    }

    /** Idrottsklubbar med säte på orten. */
    suspend fun sportsClubs(placeId: String, limit: Int = 5): List<String> {
        val q = """
            SELECT ?c ?cLabel ?n WHERE {
              ?c wdt:P159|wdt:P131 wd:$placeId ; wdt:P31/wdt:P279* wd:Q847017 ; wikibase:sitelinks ?n .
              SERVICE wikibase:label { bd:serviceParam wikibase:language "sv" . }
            } ORDER BY DESC(?n) LIMIT ${limit * 2}
        """.trimIndent()
        return sparql(q).mapNotNull { it["cLabel"] }
            .filterNot { it.matches(Regex("Q\\d+")) }
            .distinct()
            .take(limit)
    }

    /** Kända företag med huvudkontor på orten eller som grundades där. */
    suspend fun companies(placeId: String, limit: Int = 6): List<Person> {
        val q = """
            SELECT ?c ?cLabel ?desc ?n WHERE {
              ?c wdt:P159|wdt:P740 wd:$placeId ; wikibase:sitelinks ?n .
              ?c wdt:P31/wdt:P279* wd:Q4830453 .
              OPTIONAL { ?c schema:description ?desc . FILTER(LANG(?desc) = "sv") }
              SERVICE wikibase:label { bd:serviceParam wikibase:language "sv,en" . }
            } ORDER BY DESC(?n) LIMIT ${limit * 3}
        """.trimIndent()
        return sparql(q).map {
            Person(qid(it.getValue("c")), it["cLabel"] ?: "", it["desc"], it["n"]?.toIntOrNull() ?: 0)
        }.filter { it.name.isNotBlank() && !it.name.matches(Regex("Q\\d+")) }
            .distinctBy { it.id }
            .take(limit)
    }

    /** Maträtter och livsmedel som kommer från orten. */
    suspend fun localFoods(placeId: String, limit: Int = 5): List<String> {
        val q = """
            SELECT DISTINCT ?f ?fLabel WHERE {
              ?f wdt:P2341|wdt:P1071|wdt:P495 wd:$placeId .
              { ?f wdt:P31/wdt:P279* wd:Q2095 . } UNION { ?f wdt:P31/wdt:P279* wd:Q746549 . }
              SERVICE wikibase:label { bd:serviceParam wikibase:language "sv" . }
            } LIMIT ${limit * 2}
        """.trimIndent()
        return sparql(q).mapNotNull { it["fLabel"] }
            .filterNot { it.matches(Regex("Q\\d+")) }
            .distinct()
            .take(limit)
    }

    private fun fmt(d: Double) = String.format(Locale.US, "%.5f", d)
}
