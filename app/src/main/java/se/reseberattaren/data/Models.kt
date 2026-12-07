package se.reseberattaren.data

enum class Topic(val label: String) {
    ALLMANT("Om orten"),
    HISTORIA("Historia"),
    SPORT("Sport"),
    PERSONER("Personligheter"),
    FORETAG("Företag & näringsliv"),
    MAT("Matkultur"),
    MUSIK("Musik"),
    SEVARDHETER("Sevärdheter"),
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
