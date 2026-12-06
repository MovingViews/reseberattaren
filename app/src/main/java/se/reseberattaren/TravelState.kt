package se.reseberattaren

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import se.reseberattaren.data.Story

data class GpsInfo(
    val lat: Double,
    val lon: Double,
    val speedKmh: Float,
    val accuracyM: Float,
    val provider: String,
)

data class TravelUiState(
    val running: Boolean = false,
    val status: String = "Tryck på Starta resan för att börja.",
    val gps: GpsInfo? = null,
    val stories: List<Story> = emptyList(),
    val speaking: Boolean = false,
    val nearby: List<se.reseberattaren.data.Place> = emptyList(),
    val nearbyLoading: Boolean = false,
)

/** Delat tillstånd mellan förgrundstjänsten och gränssnittet. */
object TravelState {
    private val _state = MutableStateFlow(TravelUiState())
    val state: StateFlow<TravelUiState> = _state.asStateFlow()

    fun setRunning(running: Boolean) = _state.update { it.copy(running = running) }
    fun setStatus(status: String) = _state.update { it.copy(status = status) }
    fun setGps(gps: GpsInfo) = _state.update { it.copy(gps = gps) }
    fun setSpeaking(speaking: Boolean) = _state.update { it.copy(speaking = speaking) }
    fun setNearby(places: List<se.reseberattaren.data.Place>) =
        _state.update { it.copy(nearby = places, nearbyLoading = false) }
    fun setNearbyLoading(loading: Boolean) = _state.update { it.copy(nearbyLoading = loading) }
    fun addStory(story: Story) = _state.update {
        it.copy(stories = (listOf(story) + it.stories.filterNot { s -> s.place.id == story.place.id }).take(50))
    }
}
