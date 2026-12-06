package se.reseberattaren.service

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import se.reseberattaren.Settings
import se.reseberattaren.TravelState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger

/**
 * Uppläsning med Androids inbyggda talsyntes på svenska.
 * Sänker volymen på annan ljuduppspelning (t.ex. musik) medan den pratar.
 */
/** En valbar röst. [gender] är en gissning utifrån röstens namn (null = okänt). */
data class VoiceOption(val name: String, val label: String, val gender: String?, val offline: Boolean)

class Narrator(context: Context) : TextToSpeech.OnInitListener {
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()
    private val focusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        .setAudioAttributes(attributes)
        .build()

    private val tts = TextToSpeech(context.applicationContext, this)
    private var ready = false
    private val pendingBeforeInit = mutableListOf<String>()
    private val counter = AtomicInteger()
    private val inFlight = AtomicInteger()

    var languageWarning: String? = null
        private set

    private val _voices = MutableStateFlow<List<VoiceOption>>(emptyList())
    /** Svenska röster som finns installerade i telefonens talsyntes. */
    val voices: StateFlow<List<VoiceOption>> = _voices.asStateFlow()

    override fun onInit(status: Int) {
        if (status != TextToSpeech.SUCCESS) {
            languageWarning = "Talsyntesen kunde inte startas."
            TravelState.setStatus(languageWarning!!)
            return
        }
        val res = tts.setLanguage(Locale("sv", "SE"))
        if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
            languageWarning = "Svensk röst saknas. Installera den under Inställningar > Text till tal."
            TravelState.setStatus(languageWarning!!)
        }
        tts.setAudioAttributes(attributes)
        loadVoices()
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) = TravelState.setSpeaking(true)
            override fun onDone(utteranceId: String?) = finished()
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) = finished()
            override fun onError(utteranceId: String?, errorCode: Int) = finished()
            override fun onStop(utteranceId: String?, interrupted: Boolean) = finished()
        })
        ready = true
        synchronized(pendingBeforeInit) {
            pendingBeforeInit.forEach { speak(it) }
            pendingBeforeInit.clear()
        }
    }

    private fun finished() {
        if (inFlight.decrementAndGet() <= 0) {
            inFlight.set(0)
            TravelState.setSpeaking(false)
            audioManager.abandonAudioFocusRequest(focusRequest)
        }
    }

    private fun loadVoices() {
        val swedish = try {
            tts.voices.orEmpty().filter { it.locale.language == "sv" }
        } catch (e: Exception) {
            emptyList()
        }
        val sorted = swedish.sortedWith(compareBy({ it.isNetworkConnectionRequired }, { it.name }))
        _voices.value = sorted.mapIndexed { i, v ->
            val gender = guessGender(v.name, v.features.orEmpty())
            val label = buildString {
                append(gender ?: "Röst")
                append(" ${i + 1}")
                if (v.isNetworkConnectionRequired) append(" (kräver nätet)")
            }
            VoiceOption(v.name, label, gender, !v.isNetworkConnectionRequired)
        }
    }

    /** Talsyntesmotorer anger sällan kön, men många har det i röstens namn. */
    private fun guessGender(name: String, features: Set<String>): String? {
        val all = (name + " " + features.joinToString(" ")).lowercase()
        val samsung = Regex("smt([fm])[0-9]").find(all)?.groupValues?.get(1)
        return when {
            "female" in all || "kvinna" in all || samsung == "f" -> "Kvinna"
            "male" in all || samsung == "m" -> "Man"
            else -> null
        }
    }

    private fun applyVoice() {
        val s = Settings.current
        tts.setSpeechRate(s.speechRate)
        tts.setPitch(s.pitch)
        val wanted = s.voiceName?.let { name -> tts.voices.orEmpty().firstOrNull { it.name == name } }
        if (wanted != null) {
            if (tts.voice?.name != wanted.name) tts.setVoice(wanted)
        } else {
            tts.setLanguage(Locale("sv", "SE"))
        }
    }

    /** Läser upp ett kort prov med vald röst. */
    fun preview() {
        stop()
        if (Settings.current.commentator) {
            speak("Och här kommer vi nu in mot Gränna! Polkagrisarnas hemstad, mina vänner, och vilken utsikt över Vättern!")
        } else {
            speak("Hej! Jag är din reseberättare. Nu passerar vi Gränna, känt för sina polkagrisar.")
        }
    }

    val isSpeaking: Boolean get() = inFlight.get() > 0

    /** Lägger texten i kö. Långa texter delas upp i stycken. */
    fun speak(text: String) {
        if (!ready) {
            synchronized(pendingBeforeInit) { pendingBeforeInit += text }
            return
        }
        applyVoice()
        if (inFlight.get() == 0) audioManager.requestAudioFocus(focusRequest)
        val max = TextToSpeech.getMaxSpeechInputLength() - 100
        text.split("\n\n").flatMap { chunk(it, max) }.forEach { part ->
            inFlight.incrementAndGet()
            val params = Bundle()
            val id = "u${counter.incrementAndGet()}"
            if (tts.speak(part, TextToSpeech.QUEUE_ADD, params, id) != TextToSpeech.SUCCESS) finished()
            // En kort paus mellan stycken.
            inFlight.incrementAndGet()
            val pauseId = "p${counter.incrementAndGet()}"
            if (tts.playSilentUtterance(500, TextToSpeech.QUEUE_ADD, pauseId) != TextToSpeech.SUCCESS) finished()
        }
    }

    fun stop() {
        tts.stop()
        inFlight.set(0)
        TravelState.setSpeaking(false)
        audioManager.abandonAudioFocusRequest(focusRequest)
    }

    private fun chunk(text: String, max: Int): List<String> {
        if (text.length <= max) return listOf(text)
        val out = mutableListOf<String>()
        var rest = text
        while (rest.length > max) {
            val cut = rest.lastIndexOf(". ", max).takeIf { it > 0 }?.plus(1) ?: max
            out += rest.substring(0, cut)
            rest = rest.substring(cut).trim()
        }
        if (rest.isNotBlank()) out += rest
        return out
    }
}
