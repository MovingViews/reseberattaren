package se.reseberattaren.data

import se.reseberattaren.AppSettings

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlin.math.min

/**
 * Bygger ett talat "livereferat" om en ort utifrån Wikipedia och Wikidata.
 * Varje delhämtning får misslyckas utan att hela berättelsen faller.
 */
object StoryBuilder {

    private val musicWords = listOf(
        "musiker", "sångare", "sångerska", "sångar", "kompositör", "tonsättare", "låtskrivare",
        "gitarrist", "trumslagare", "pianist", "basist", "rappare", "dirigent", "violinist",
        "artist", "operasång", "dj", "band", "popsång", "rocksång", "jazz", "organist",
    )
    private val sportWords = listOf(
        "fotboll", "ishockey", "hockey", "bandy", "handboll", "basket", "innebandy", "idrott",
        "friidrott", "skidåk", "längdåk", "alpin", "skidskytt", "simmare", "simning", "tennis",
        "golf", "brottare", "boxare", "cyklist", "löpare", "spelare", "målvakt", "tränare",
        "olympi", "orienterare", "bordtennis", "skridsko", "konståk", "racerförare", "speedway",
        "travkusk", "ryttare", "seglare", "kanot", "roddare", "volleyboll", "spjut", "höjdhopp",
    )
    private val businessWords = listOf(
        "företagare", "entreprenör", "affärsman", "affärskvinna", "affärsperson", "grundare",
        "grundade", "vd", "verkställande direktör", "direktör", "industriman", "industrialist",
        "finansman", "bankir", "köpman", "grosshandlare", "fabrikör", "redare", "näringslivs",
        "investerare", "företagsledare", "styrelseordförande", "miljardär", "brukspatron",
    )
    private val sportEventWords = listOf(
        "mästerskap", "vm ", "em ", "sm ", "olympiska", "match", "final", "cup", "turnering",
        "lopp", "rally", "grand prix", "tävling", "derby", "säsong", "spel", "championship",
        "marathon", "maraton", "vasaloppet", "allsvenskan", "elitserien", "speedway",
    )

    private fun String?.hasAny(words: List<String>): Boolean {
        val s = (this ?: return false).lowercase() + " "
        return words.any { it in s }
    }

    fun isMusician(p: Person) = p.description.hasAny(musicWords)
    fun isAthlete(p: Person) = p.description.hasAny(sportWords) && !isMusician(p)
    fun isBusinessPerson(p: Person) = p.description.hasAny(businessWords) && !isMusician(p) && !isAthlete(p)
    fun isSportEvent(e: Event) = (e.name + " " + (e.description ?: "")).hasAny(sportEventWords)

    private fun sectionMatches(title: String, topic: Topic): Boolean {
        val t = title.lowercase()
        return when (topic) {
            Topic.HISTORIA -> "histori" in t
            Topic.SPORT -> listOf("sport", "idrott", "fotboll", "ishockey", "bandy").any { it in t }
            Topic.PERSONER -> listOf("kända personer", "personer", "personligheter", "kändisar", "kända").any { it in t }
            Topic.MAT -> Regex("""\bmat\b|matkultur|kök|kulinar|gastronom|restaurang|delikatess""").containsMatchIn(t)
            Topic.MUSIK -> "musik" in t
            Topic.FORETAG -> listOf("näringsliv", "ekonomi", "industri", "företag", "handel").any { it in t }
            Topic.GEOGRAFI -> listOf("geografi", "natur", "läge", "landskap").any { it in t }
            Topic.ALLMANT, Topic.SEVARDHETER, Topic.HANDELSER, Topic.BYGGNADER,
            Topic.RESTAURANGER, Topic.AKTIVITETER -> false
        }
    }

    /** Tar de första [n] meningarna ur en text. */
    fun sentences(text: String, n: Int, maxChars: Int = 700): String {
        if (text.isBlank()) return ""
        // Dela på punkt/utrop/fråga följt av mellanslag och versal/siffra.
        val parts = text.split(Regex("""(?<=[.!?])\s+(?=[A-ZÅÄÖ0-9"«])"""))
        val sb = StringBuilder()
        for (p in parts.take(n)) {
            if (sb.isNotEmpty() && sb.length + p.length > maxChars) break
            if (sb.isNotEmpty()) sb.append(' ')
            sb.append(p)
        }
        // Ta bort parenteser (uttal, årtal i listor m.m.) som låter konstigt i uppläsning.
        return sb.toString()
            .replace(Regex("""\s*\([^()]*\)"""), "")
            .replace(Regex("""\s+"""), " ")
            .trim()
    }

    private val commentatorIntros = listOf(
        "Och här kommer vi nu in mot %s!",
        "Hallå där! Nu passerar vi %s, och det här är en ort med mycket att berätta.",
        "Och nu, kära resenärer, är det dags för %s!",
        "Vi rullar vidare, och där ser vi %s!",
    )

    private val commentator get() = se.reseberattaren.Settings.current.commentator

    private fun introLine(name: String): String =
        if (commentator) commentatorIntros.random().format(name) else "Nu passerar vi $name."

    /** Rubrik före ett ämne, livligare i kommentatorläget. */
    private fun heading(normal: String, lively: String) = if (commentator) lively else normal

    private fun listJoin(items: List<String>): String = when (items.size) {
        0 -> ""
        1 -> items[0]
        else -> items.dropLast(1).joinToString(", ") + " och " + items.last()
    }

    private fun personPhrase(p: Person): String =
        if (!p.description.isNullOrBlank()) "${p.name}, ${p.description}" else p.name

    private fun eventPhrase(e: Event): String =
        if (e.year != null && !e.name.contains(e.year.toString())) "${e.name} år ${e.year}" else e.name

    private suspend fun <T> safe(block: suspend () -> T): T? =
        try { block() } catch (e: Exception) { null }

    /**
     * Kommer ihåg vilken kommun/vilket län senaste berättelsen gällde, så att det
     * inte upprepas när man fortfarande är i samma område.
     */
    class RegionMemory {
        @Volatile var last: Region? = null
    }

    /** Används under resan. Ruttplaneringen har en egen. */
    val travelMemory = RegionMemory()

    private fun n(level: Level, short: Int, long: Int) = if (level == Level.MER) long else short

    /** "Här bor ungefär 12 300 invånare." – bara för orter med fler än 3 000 invånare. */
    private fun populationLine(pop: Long?): String? {
        if (pop == null || pop <= 3000) return null
        val rounded = if (pop < 100_000) (pop + 50) / 100 * 100 else (pop + 500) / 1000 * 1000
        val text = String.format(java.util.Locale("sv", "SE"), "%,d", rounded).replace('\u00A0', ' ')
        return "Här bor ungefär $text invånare."
    }

    /** Tar bort meningar som bara upprepar kommun/län när vi redan är i samma område. */
    private fun withoutRegion(text: String, region: Region): String {
        if (region.labels.isEmpty()) return text
        val parts = text.split(Regex("""(?<=[.!?])\s+"""))
        return parts.filterNot { sentence -> region.labels.any { it.isNotBlank() && sentence.contains(it) } }
            .joinToString(" ")
    }

    /** Kort berättelse om en sevärdhet: ingress och ev. historik. */
    private suspend fun buildSight(place: Place, settings: AppSettings): Story {
        val level = settings.level(Topic.SEVARDHETER).takeIf { it != Level.AV } ?: Level.KORT
        val article = place.articleTitle?.let { safe { Wikipedia.article(it) } }
        val segments = mutableListOf<StorySegment>()
        val intro = buildString {
            append("I närheten finns ${place.name}")
            if (!place.description.isNullOrBlank()) append(", ${place.description}")
            append('.')
            val lead = article?.lead?.let { sentences(it, n(level, 2, 4)) }.orEmpty()
            if (lead.isNotBlank()) append(' ').append(lead)
        }
        segments += StorySegment(null, intro)
        if (level == Level.MER) {
            val hist = article?.sections?.firstOrNull { "histori" in it.title.lowercase() && it.text.length > 40 }
            if (hist != null) segments += StorySegment(Topic.HISTORIA, sentences(hist.text, 3))
        }
        return Story(place, segments)
    }

    suspend fun build(
        place: Place,
        settings: AppSettings = se.reseberattaren.Settings.current,
        memory: RegionMemory = travelMemory,
    ): Story = if (place.isSight) buildSight(place, settings) else buildPlace(place, settings, memory)

    private suspend fun buildPlace(place: Place, settings: AppSettings, memory: RegionMemory): Story = coroutineScope {
        fun on(t: Topic) = settings.level(t) != Level.AV
        fun lvl(t: Topic) = settings.level(t)

        val articleJob = async { place.articleTitle?.let { safe { Wikipedia.article(it) } } }
        val regionJob = async { safe { Wikidata.region(place.id) } }
        val needPeople = on(Topic.PERSONER) || on(Topic.MUSIK) || on(Topic.SPORT) || on(Topic.FORETAG)
        val needEvents = on(Topic.HANDELSER) || on(Topic.SPORT)
        val peopleJob = async { if (needPeople) safe { Wikidata.peopleBornIn(place.id) } else null }
        val eventsJob = async { if (needEvents) safe { Wikidata.eventsAt(place.id) } else null }
        val clubsJob = async { if (on(Topic.SPORT)) safe { Wikidata.sportsClubs(place.id) } else null }
        val companiesJob = async { if (on(Topic.FORETAG)) safe { Wikidata.companies(place.id) } else null }
        val foodJob = async { if (on(Topic.MAT)) safe { Wikidata.localFoods(place.id) } else null }
        val geoJob = async { if (on(Topic.GEOGRAFI)) safe { Wikidata.geography(place.id) } else null }
        val buildingsJob = async {
            if (on(Topic.BYGGNADER) && place.lat != null && place.lon != null) {
                safe { Wikidata.historicBuildings(place.lat, place.lon) }
            } else null
        }

        val restaurantsJob = async {
            if (on(Topic.RESTAURANGER) && place.lat != null && place.lon != null) {
                safe { OpenStreetMap.restaurants(place.lat, place.lon, limit = n(lvl(Topic.RESTAURANGER), 3, 6)) }
            } else null
        }
        val activitiesJob = async {
            if (on(Topic.AKTIVITETER) && place.lat != null && place.lon != null) {
                // Bredare sökning i hög fart (motorväg) och kring större städer.
                val speed = se.reseberattaren.TravelState.state.value.gps?.speedKmh ?: 0f
                val pop = place.population ?: 0L
                var wideKm = 10
                if (speed > 70f) wideKm += 15
                if (pop > 20_000) wideKm += 5
                if (pop > 100_000) wideKm += 10
                safe {
                    OpenStreetMap.activities(
                        place.lat, place.lon,
                        radiusM = 10_000,
                        wideRadiusM = min(wideKm, 40) * 1000,
                        limit = n(lvl(Topic.AKTIVITETER), 3, 6),
                    )
                }
            } else null
        }

        val article = articleJob.await()
        val region = regionJob.await() ?: Region(emptyList())
        val people = peopleJob.await().orEmpty()
        val events = eventsJob.await().orEmpty()
        val clubs = clubsJob.await().orEmpty()
        val foods = foodJob.await().orEmpty()
        val companies = companiesJob.await().orEmpty()
        val geo = geoJob.await()
        val buildings = buildingsJob.await().orEmpty()

        val sameRegion = region.key != null && region.key == memory.last?.key
        if (region.key != null) memory.last = region

        val segments = mutableListOf<StorySegment>()

        fun sectionText(topic: Topic, vararg keys: String): String {
            val sec = article?.sections?.firstOrNull { s ->
                val t = s.title.lowercase()
                (sectionMatches(s.title, topic) || keys.any { it in t }) && s.text.length > 40
            }
            return sec?.let { sentences(it.text, n(lvl(topic), 2, 4)) }.orEmpty()
        }

        // Intro: alltid ortens namn. "Om orten" styr hur mycket mer.
        val intro = buildString {
            append(introLine(place.name))
            populationLine(place.population)?.let { append(' ').append(it) }
            if (on(Topic.ALLMANT)) {
                var lead = article?.lead?.let { sentences(it, n(lvl(Topic.ALLMANT), 2, 4)) }.orEmpty()
                if (sameRegion) lead = withoutRegion(lead, region)
                if (lead.isNotBlank()) append(' ').append(lead)
            } else if (!sameRegion && region.labels.isNotEmpty()) {
                // Kort om var vi är, men bara när området har bytts.
                append(" Vi är nu i ${region.labels.first()}.")
            }
        }
        segments += StorySegment(null, intro)

        if (on(Topic.GEOGRAFI)) {
            val text = buildString {
                val (waters, elev) = geo ?: (emptyList<String>() to null)
                if (waters.isNotEmpty()) append("${place.name} ligger vid ${listJoin(waters.take(3))}.")
                if (elev != null && elev > 0) {
                    if (isNotEmpty()) append(' ')
                    append("Orten ligger ungefär $elev meter över havet.")
                }
                val s = sectionText(Topic.GEOGRAFI, "geografi", "natur", "läge", "landskap", "topografi")
                if (s.isNotBlank()) {
                    if (isNotEmpty()) append(' ')
                    append(if (sameRegion) withoutRegion(s, region) else s)
                }
            }
            if (text.isNotBlank()) segments += StorySegment(Topic.GEOGRAFI, text)
        }

        if (on(Topic.HISTORIA)) {
            val s = sectionText(Topic.HISTORIA)
            if (s.isNotBlank()) {
                segments += StorySegment(Topic.HISTORIA, heading("Lite historia: ", "Vi tar en titt i historieböckerna! ") + s)
            }
        }

        if (on(Topic.HANDELSER)) {
            val hist = events.filterNot { isSportEvent(it) }.take(n(lvl(Topic.HANDELSER), 2, 5))
            if (hist.isNotEmpty()) {
                segments += StorySegment(
                    Topic.HANDELSER,
                    "Historiska händelser här: " + listJoin(hist.map { eventPhrase(it) }) + ".",
                )
            }
        }

        if (on(Topic.BYGGNADER)) {
            val list = buildings.take(n(lvl(Topic.BYGGNADER), 2, 5))
            if (list.isNotEmpty()) {
                segments += StorySegment(
                    Topic.BYGGNADER,
                    heading("Historiska byggnader i närheten är ", "Och titta, här finns historiska pärlor som ") +
                        listJoin(list.map { personPhrase(it) }) + ".",
                )
            }
        }

        if (on(Topic.SPORT)) {
            val ln = n(lvl(Topic.SPORT), 2, 4)
            val text = buildString {
                val s = sectionText(Topic.SPORT)
                if (s.isNotBlank()) append(heading("Om sporten: ", "Och så till sporten, det här är riktigt intressant! ")).append(s)
                if (clubs.isNotEmpty()) {
                    if (isNotEmpty()) append(' ')
                    append("Kända klubbar här är ${listJoin(clubs.take(ln + 1))}.")
                }
                val sportEvents = events.filter { isSportEvent(it) }.take(ln)
                if (sportEvents.isNotEmpty()) {
                    if (isNotEmpty()) append(' ')
                    append("Orten har varit värd för ${listJoin(sportEvents.map { eventPhrase(it) })}.")
                }
                val athletes = people.filter { isAthlete(it) }.take(ln + 1)
                if (athletes.isNotEmpty()) {
                    if (isNotEmpty()) append(' ')
                    append(heading("Härifrån kommer idrottare som ", "Och vilka idrottare härifrån! Vi har ") +
                        "${listJoin(athletes.map { personPhrase(it) })}.")
                }
            }
            if (text.isNotBlank()) segments += StorySegment(Topic.SPORT, text)
        }

        if (on(Topic.PERSONER)) {
            val others = people.filterNot { isMusician(it) || isAthlete(it) || isBusinessPerson(it) }
                .take(n(lvl(Topic.PERSONER), 2, 5))
            val text = buildString {
                if (others.isNotEmpty()) {
                    append("Kända personer som är födda här är bland andra ")
                    append(listJoin(others.map { personPhrase(it) })).append('.')
                } else {
                    val s = sectionText(Topic.PERSONER)
                    if (s.isNotBlank()) append("Kända personer: ").append(s)
                }
            }
            if (text.isNotBlank()) segments += StorySegment(Topic.PERSONER, text)
        }

        if (on(Topic.FORETAG)) {
            val ln = n(lvl(Topic.FORETAG), 2, 4)
            val text = buildString {
                if (companies.isNotEmpty()) {
                    append(heading("Näringsliv: här finns ", "Och näringslivet, här har vi tunga namn! Här finns "))
                    append(listJoin(companies.take(ln + 1).map { personPhrase(it) })).append('.')
                }
                val profiles = people.filter { isBusinessPerson(it) }.take(ln)
                if (profiles.isNotEmpty()) {
                    if (isNotEmpty()) append(' ')
                    append("Kända företagsprofiler härifrån är ")
                    append(listJoin(profiles.map { personPhrase(it) })).append('.')
                }
                if (isEmpty()) {
                    val s = sectionText(Topic.FORETAG)
                    if (s.isNotBlank()) append("Om näringslivet: ").append(s)
                }
            }
            if (text.isNotBlank()) segments += StorySegment(Topic.FORETAG, text)
        }

        if (on(Topic.MAT)) {
            val text = buildString {
                val s = sectionText(Topic.MAT)
                if (s.isNotBlank()) append(heading("Om matkulturen: ", "Nu blir det mat, och här bjuds det på godsaker! ")).append(s)
                if (foods.isNotEmpty()) {
                    if (isNotEmpty()) append(' ')
                    append("Lokala specialiteter härifrån är ${listJoin(foods)}.")
                }
            }
            if (text.isNotBlank()) segments += StorySegment(Topic.MAT, text)
        }

        if (on(Topic.MUSIK)) {
            val text = buildString {
                val musicians = people.filter { isMusician(it) }.take(n(lvl(Topic.MUSIK), 2, 5))
                if (musicians.isNotEmpty()) {
                    append(heading("Musik: härifrån kommer ", "Och musiken, mina vänner! Härifrån kommer "))
                    append(listJoin(musicians.map { personPhrase(it) })).append('.')
                }
                if (lvl(Topic.MUSIK) == Level.MER || musicians.isEmpty()) {
                    val s = sectionText(Topic.MUSIK)
                    if (s.isNotBlank()) {
                        if (isNotEmpty()) append(' ')
                        append(s)
                    }
                }
            }
            if (text.isNotBlank()) segments += StorySegment(Topic.MUSIK, text)
        }

        fun poiPhrase(p: Poi) = buildString {
            append(p.name)
            if (p.kind != null) append(", ${p.kind}")
            val d = p.distanceKm
            if (d != null && d >= 3) append(", cirka ${Math.round(d)} kilometer bort")
        }

        if (on(Topic.RESTAURANGER)) {
            val list = restaurantsJob.await().orEmpty()
            if (list.isNotEmpty()) {
                segments += StorySegment(
                    Topic.RESTAURANGER,
                    heading("Vill du äta här finns till exempel ", "Och är man hungrig, då rekommenderas ") +
                        listJoin(list.map { poiPhrase(it) }) + ".",
                )
            }
        }

        if (on(Topic.AKTIVITETER)) {
            val list = activitiesJob.await().orEmpty()
            if (list.isNotEmpty()) {
                segments += StorySegment(
                    Topic.AKTIVITETER,
                    heading("Att göra i närheten: ", "Och vill man hitta på något, här finns ") +
                        listJoin(list.map { poiPhrase(it) }) + ".",
                )
            }
        }

        Story(place, segments)
    }
}
