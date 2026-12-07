package se.reseberattaren.data

enum class Topic(val label: String) {
    ALLMANT("Om orten"),
    GEOGRAFI("Geografi"),
    HISTORIA("Historia"),
    HANDELSER("Historiska händelser"),
    BYGGNADER("Historiska byggnader"),
    SPORT("Sport"),
    PERSONER("Personligheter"),
    FORETAG("Företag & näringsliv"),
    MAT("Matkultur"),
    MUSIK("Musik"),
    RESTAURANGER("Restauranger"),
    AKTIVITETER("Aktiviteter"),
    SEVARDHETER("Sevärdheter"),
}

/** Hur mycket som ska berättas inom en kategori. */
enum class Level(val label: String) {
    AV("Av"),
    KORT("Kort"),
    MER("Utförligt"),
}

/** Region (kommun, län) som orten ligger i. */
data class Region(val labels: List<String>) {
    val key: String? get() = labels.firstOrNull()
}

data class Place(
    val id: String,            // Wikidata-id, t.ex. "Q1754"
    val name: String,
    val lat: Double?,
    val lon: Double?,
    val population: Long?,
    val distanceKm: Double?,
    val articleTitle: String?, // svensk Wikipedia-artikel
    val isSight: Boolean = false,      // sevärdhet/plats i stället för ort
    val description: String? = null,   // kort beskrivning från Wikidata
) {
    val wikipediaUrl: String?
        get() = articleTitle?.let { "https://sv.wikipedia.org/wiki/" + it.replace(' ', '_') }
}

data class Person(val id: String, val name: String, val description: String?, val sitelinks: Int)

data class Event(val id: String, val name: String, val description: String?, val year: Int?, val sitelinks: Int)

data class StorySegment(val topic: Topic?, val text: String)

data class Story(
    val place: Place,
    val segments: List<StorySegment>,
    val createdAt: Long = System.currentTimeMillis(),
) {
    val fullText: String get() = segments.joinToString("\n\n") { it.text }
}
