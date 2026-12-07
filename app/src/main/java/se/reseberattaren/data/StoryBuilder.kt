package se.reseberattaren.data

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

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
            Topic.ALLMANT, Topic.SEVARDHETER -> false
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

    /** Kort berättelse om en sevärdhet: ingress och ev. historik. */
    private suspend fun buildSight(place: Place, detailed: Boolean): Story {
        val article = place.articleTitle?.let { safe { Wikipedia.article(it) } }
        val segments = mutableListOf<StorySegment>()
        val intro = buildString {
            append("I närheten finns ${place.name}")
            if (!place.description.isNullOrBlank()) append(", ${place.description}")
            append('.')
            val lead = article?.lead?.let { sentences(it, if (detailed) 4 else 3) }.orEmpty()
            if (lead.isNotBlank()) append(' ').append(lead)
        }
        segments += StorySegment(null, intro)
        val hist = article?.sections?.firstOrNull { "histori" in it.title.lowercase() && it.text.length > 40 }
        if (hist != null) segments += StorySegment(Topic.HISTORIA, sentences(hist.text, if (detailed) 4 else 2))
        return Story(place, segments)
    }

    suspend fun build(place: Place, topics: Set<Topic>, detailed: Boolean): Story =
        if (place.isSight) buildSight(place, detailed) else buildPlace(place, topics, detailed)

    private suspend fun buildPlace(place: Place, topics: Set<Topic>, detailed: Boolean): Story = coroutineScope {
        val articleJob = async { place.articleTitle?.let { safe { Wikipedia.article(it) } } }
        val needPeople = Topic.PERSONER in topics || Topic.MUSIK in topics || Topic.SPORT in topics ||
            Topic.FORETAG in topics
        val needEvents = Topic.HISTORIA in topics || Topic.SPORT in topics
        val peopleJob = async { if (needPeople) safe { Wikidata.peopleBornIn(place.id) } else null }
        val eventsJob = async { if (needEvents) safe { Wikidata.eventsAt(place.id) } else null }
        val clubsJob = async { if (Topic.SPORT in topics) safe { Wikidata.sportsClubs(place.id) } else null }
        val companiesJob = async { if (Topic.FORETAG in topics) safe { Wikidata.companies(place.id) } else null }
        val foodJob = async { if (Topic.MAT in topics) safe { Wikidata.localFoods(place.id) } else null }

        val article = articleJob.await()
        val people = peopleJob.await().orEmpty()
        val events = eventsJob.await().orEmpty()
        val clubs = clubsJob.await().orEmpty()
        val foods = foodJob.await().orEmpty()
        val companies = companiesJob.await().orEmpty()

        val sentN = if (detailed) 4 else 2
        val listN = if (detailed) 4 else 2
        val segments = mutableListOf<StorySegment>()

        fun sectionText(topic: Topic): String {
            val sec = article?.sections?.firstOrNull { sectionMatches(it.title, topic) && it.text.length > 40 }
            return sec?.let { sentences(it.text, sentN) }.orEmpty()
        }

        // Intro
        val intro = buildString {
            append(introLine(place.name))
            if (Topic.ALLMANT in topics) {
                val lead = article?.lead?.let { sentences(it, if (detailed) 3 else 2) }.orEmpty()
                if (lead.isNotBlank()) append(' ').append(lead)
            }
        }
        segments += StorySegment(null, intro)

        if (Topic.HISTORIA in topics) {
            val text = buildString {
                val s = sectionText(Topic.HISTORIA)
                if (s.isNotBlank()) append(heading("Lite historia: ", "Vi tar en titt i historieböckerna! ")).append(s)
                val hist = events.filterNot { isSportEvent(it) }.take(listN)
                if (hist.isNotEmpty()) {
                    if (isNotEmpty()) append(' ')
                    append("Här har bland annat följande hänt: ")
                    append(listJoin(hist.map { eventPhrase(it) })).append('.')
                }
            }
            if (text.isNotBlank()) segments += StorySegment(Topic.HISTORIA, text)
        }

        if (Topic.SPORT in topics) {
            val text = buildString {
                val s = sectionText(Topic.SPORT)
                if (s.isNotBlank()) append(heading("Om sporten: ", "Och så till sporten, det här är riktigt intressant! ")).append(s)
                if (clubs.isNotEmpty()) {
                    if (isNotEmpty()) append(' ')
                    append("Kända klubbar här är ${listJoin(clubs.take(listN + 1))}.")
                }
                val sportEvents = events.filter { isSportEvent(it) }.take(listN)
                if (sportEvents.isNotEmpty()) {
                    if (isNotEmpty()) append(' ')
                    append("Orten har varit värd för ${listJoin(sportEvents.map { eventPhrase(it) })}.")
                }
                val athletes = people.filter { isAthlete(it) }.take(listN + 1)
                if (athletes.isNotEmpty()) {
                    if (isNotEmpty()) append(' ')
                    append(heading("Härifrån kommer idrottare som ", "Och vilka idrottare härifrån! Vi har ") + "${listJoin(athletes.map { personPhrase(it) })}.")
                }
            }
            if (text.isNotBlank()) segments += StorySegment(Topic.SPORT, text)
        }

        if (Topic.PERSONER in topics) {
            val others = people.filterNot { isMusician(it) || isAthlete(it) || isBusinessPerson(it) }.take(listN + 1)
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

        if (Topic.FORETAG in topics) {
            val text = buildString {
                if (companies.isNotEmpty()) {
                    append(heading("Näringsliv: här finns ", "Och näringslivet, här har vi tunga namn! Här finns "))
                    append(listJoin(companies.take(listN + 1).map { personPhrase(it) })).append('.')
                }
                val profiles = people.filter { isBusinessPerson(it) }.take(listN)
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

        if (Topic.MAT in topics) {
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

        if (Topic.MUSIK in topics) {
            val text = buildString {
                val musicians = people.filter { isMusician(it) }.take(listN + 1)
                if (musicians.isNotEmpty()) {
                    append(heading("Musik: härifrån kommer ", "Och musiken, mina vänner! Härifrån kommer "))
                    append(listJoin(musicians.map { personPhrase(it) })).append('.')
                }
                val s = sectionText(Topic.MUSIK)
                if (s.isNotBlank()) {
                    if (isNotEmpty()) append(' ')
                    append(s)
                }
            }
            if (text.isNotBlank()) segments += StorySegment(Topic.MUSIK, text)
        }

        Story(place, segments)
    }
}
