package se.reseberattaren.data

data class Article(val lead: String, val sections: List<Section>)

data class Section(val title: String, val level: Int, val text: String)

/** Hämtar och delar upp svenska Wikipedia-artiklar i rubriker. */
object Wikipedia {
    suspend fun article(title: String): Article? {
        val json = Http.getJson(
            "https://sv.wikipedia.org/w/api.php?action=query&format=json&formatversion=2" +
                "&prop=extracts&explaintext=1&exsectionformat=wiki&redirects=1&titles=" + Http.enc(title)
        )
        val pages = json.getJSONObject("query").getJSONArray("pages")
        if (pages.length() == 0) return null
        val extract = pages.getJSONObject(0).optString("extract", "")
        if (extract.isBlank()) return null
        return parse(extract)
    }

    private val headerRegex = Regex("""^(={2,6})\s*(.+?)\s*\1\s*$""")

    fun parse(text: String): Article {
        val lines = text.lines()
        data class H(val index: Int, val level: Int, val title: String)
        val headers = lines.mapIndexedNotNull { i, line ->
            headerRegex.matchEntire(line.trim())?.let { H(i, it.groupValues[1].length, it.groupValues[2]) }
        }
        val leadEnd = headers.firstOrNull()?.index ?: lines.size
        val lead = clean(lines.subList(0, leadEnd))
        val sections = headers.mapIndexed { n, h ->
            // En sektion sträcker sig till nästa rubrik på samma eller högre nivå
            // och inkluderar underrubrikernas text.
            val end = headers.drop(n + 1).firstOrNull { it.level <= h.level }?.index ?: lines.size
            val body = lines.subList(h.index + 1, end).filterNot { headerRegex.matches(it.trim()) }
            Section(h.title, h.level, clean(body))
        }
        return Article(lead, sections)
    }

    private fun clean(lines: List<String>): String =
        lines.map { it.trim() }
            .filter { it.isNotEmpty() }
            .joinToString(" ")
            .replace(Regex("""\s+"""), " ")
            .trim()
}
