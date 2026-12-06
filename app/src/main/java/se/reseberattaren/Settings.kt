package se.reseberattaren

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import se.reseberattaren.data.Topic

data class AppSettings(
    val topics: Set<Topic> = Topic.entries.toSet(),
    val detailed: Boolean = false,
    val speechRate: Float = 1.0f,
    val includeSmallPlaces: Boolean = true,
    val voiceName: String? = null,   // null = talsyntesens standardröst
    val pitch: Float = 1.0f,         // lägre = mörkare röst, högre = ljusare
    val commentator: Boolean = false, // berätta i livlig sportkommentatorstil
)

/** Enkla inställningar som sparas i SharedPreferences och exponeras som StateFlow. */
object Settings {
    private lateinit var prefs: SharedPreferences
    private val _state = MutableStateFlow(AppSettings())
    val state: StateFlow<AppSettings> = _state.asStateFlow()
    val current: AppSettings get() = _state.value

    fun init(context: Context) {
        prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
        val topics = prefs.getStringSet("topics", null)
            ?.mapNotNull { name -> Topic.entries.firstOrNull { it.name == name } }
            ?.toSet()
            ?: Topic.entries.toSet()
        _state.value = AppSettings(
            topics = topics,
            detailed = prefs.getBoolean("detailed", false),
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
            .putStringSet("topics", s.topics.map { it.name }.toSet())
            .putBoolean("detailed", s.detailed)
            .putFloat("speechRate", s.speechRate)
            .putBoolean("smallPlaces", s.includeSmallPlaces)
            .putString("voiceName", s.voiceName)
            .putFloat("pitch", s.pitch)
            .putBoolean("commentator", s.commentator)
            .apply()
    }
}
