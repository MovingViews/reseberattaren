package se.reseberattaren

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import se.reseberattaren.data.Level
import se.reseberattaren.data.Topic

data class AppSettings(
    /** Nivå per kategori. Saknas en kategori gäller Kort. */
    val levels: Map<Topic, Level> = emptyMap(),
    val speechRate: Float = 1.0f,
    val includeSmallPlaces: Boolean = true,
    val voiceName: String? = null,   // null = talsyntesens standardröst
    val pitch: Float = 1.0f,         // lägre = mörkare röst, högre = ljusare
    val commentator: Boolean = false, // berätta i livlig sportkommentatorstil
) {
    fun level(t: Topic): Level = levels[t] ?: Level.KORT
    val topics: Set<Topic> get() = Topic.entries.filter { level(it) != Level.AV }.toSet()
}

/** Enkla inställningar som sparas i SharedPreferences och exponeras som StateFlow. */
object Settings {
    private lateinit var prefs: SharedPreferences
    private val _state = MutableStateFlow(AppSettings())
    val state: StateFlow<AppSettings> = _state.asStateFlow()
    val current: AppSettings get() = _state.value

    fun init(context: Context) {
        prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
        // Format: "HISTORIA=MER;SPORT=AV;…". Kategorier som saknas är Kort.
        val levels = mutableMapOf<Topic, Level>()
        prefs.getString("levels", null)?.split(';')?.forEach { pair ->
            val (t, l) = pair.split('=').let { (it.getOrNull(0) ?: "") to (it.getOrNull(1) ?: "") }
            val topic = Topic.entries.firstOrNull { it.name == t }
            val level = Level.entries.firstOrNull { it.name == l }
            if (topic != null && level != null) levels[topic] = level
        } ?: run {
            // Flytta över inställningar från äldre versioner.
            val detailed = prefs.getBoolean("detailed", false)
            val disabled = prefs.getStringSet("disabledTopics", null).orEmpty()
            Topic.entries.forEach { t ->
                levels[t] = when {
                    t.name in disabled -> Level.AV
                    detailed -> Level.MER
                    else -> Level.KORT
                }
            }
        }
        _state.value = AppSettings(
            levels = levels,
            speechRate = prefs.getFloat("speechRate", 1.0f),
            includeSmallPlaces = prefs.getBoolean("smallPlaces", true),
            voiceName = prefs.getString("voiceName", null),
            pitch = prefs.getFloat("pitch", 1.0f),
            commentator = prefs.getBoolean("commentator", false),
        )
    }

    fun update(transform: (AppSettings) -> AppSettings) {
        val s = transform(_state.value)
        _state.value = s
        prefs.edit()
            .putString("levels", s.levels.entries.joinToString(";") { "${it.key.name}=${it.value.name}" })
            .putFloat("speechRate", s.speechRate)
            .putBoolean("smallPlaces", s.includeSmallPlaces)
            .putString("voiceName", s.voiceName)
            .putFloat("pitch", s.pitch)
            .putBoolean("commentator", s.commentator)
            .apply()
    }
}
