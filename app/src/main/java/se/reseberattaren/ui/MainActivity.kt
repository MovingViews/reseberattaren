package se.reseberattaren.ui

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import se.reseberattaren.ReseApp
import se.reseberattaren.Settings
import se.reseberattaren.TravelState
import se.reseberattaren.data.Level
import se.reseberattaren.data.RoutePlanner
import se.reseberattaren.data.Story
import se.reseberattaren.data.StoryBuilder
import se.reseberattaren.data.Topic
import se.reseberattaren.data.Wikidata
import se.reseberattaren.service.Narrator
import se.reseberattaren.service.TravelService
import java.util.Locale

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val narrator = (application as ReseApp).narrator
        setContent {
            val dark = androidx.compose.foundation.isSystemInDarkTheme()
            MaterialTheme(
                colorScheme = if (dark) darkColorScheme(primary = Color(0xFF8CC4F0))
                else lightColorScheme(primary = Color(0xFF1E5A8C))
            ) {
                MainScreen(narrator)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(narrator: Narrator) {
    val context = LocalContext.current
    val state by TravelState.state.collectAsStateWithLifecycle()
    val settings by Settings.state.collectAsStateWithLifecycle()
    val voices by narrator.voices.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var showSettings by remember { mutableStateOf(false) }
    var testPlace by remember { mutableStateOf("") }

    val permissions = buildList {
        add(Manifest.permission.ACCESS_FINE_LOCATION)
        add(Manifest.permission.ACCESS_COARSE_LOCATION)
        if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
    }.toTypedArray()

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        if (result[Manifest.permission.ACCESS_FINE_LOCATION] == true) {
            TravelService.start(context)
        } else {
            TravelState.setStatus("Appen behöver tillgång till exakt plats (GPS) för att kunna berätta under resan.")
        }
    }

    fun startTrip() {
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        if (granted) TravelService.start(context) else launcher.launch(permissions)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Reseberättaren") },
                actions = {
                    TextButton(onClick = { showSettings = !showSettings }) {
                        Text(if (showSettings) "Stäng inställningar" else "Inställningar")
                    }
                },
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(state.status, style = MaterialTheme.typography.bodyLarge)
                        state.gps?.let { g ->
                            Text(
                                String.format(
                                    Locale("sv"), "%s: %.4f, %.4f · %.0f km/h · ±%.0f m",
                                    g.provider.uppercase(), g.lat, g.lon, g.speedKmh, g.accuracyM,
                                ),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (!state.running) {
                                Button(onClick = { startTrip() }) { Text("Starta resan") }
                            } else {
                                Button(
                                    onClick = { TravelService.stop(context) },
                                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                                ) { Text("Avsluta resan") }
                                OutlinedButton(onClick = { TravelService.narrateNow(context) }) { Text("Berätta nu") }
                            }
                            if (state.speaking) {
                                OutlinedButton(onClick = { narrator.stop() }) { Text("Tyst") }
                            }
                        }
                        Text(
                            "Följer telefonens GPS automatiskt, ingen rutt behövs. Du kan låsa skärmen under resan.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }

            item { TopicsCard() }

            item { NearbyCard(narrator) }

            item { RouteCard() }

            if (showSettings) {
                item { SettingsCard(narrator, voices) }
                item {
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Prova hemifrån", fontWeight = FontWeight.Bold)
                            Text("Skriv en ort så berättar appen om den som om du åkte förbi.",
                                style = MaterialTheme.typography.bodySmall)
                            OutlinedTextField(
                                value = testPlace,
                                onValueChange = { testPlace = it },
                                label = { Text("Ort, t.ex. Gränna") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Button(
                                enabled = testPlace.isNotBlank(),
                                onClick = {
                                    scope.launch {
                                        try {
                                            TravelState.setStatus("Söker efter $testPlace…")
                                            val place = Wikidata.searchPlace(testPlace.trim())
                                            if (place == null) {
                                                TravelState.setStatus("Hittade ingen ort som heter \"$testPlace\".")
                                                return@launch
                                            }
                                            TravelState.setStatus("Hämtar fakta om ${place.name}…")
                                            val story = StoryBuilder.build(place)
                                            TravelState.addStory(story)
                                            TravelState.setStatus("Berättar om ${place.name}.")
                                            narrator.stop()
                                            narrator.speak(story.fullText)
                                        } catch (e: Exception) {
                                            TravelState.setStatus("Kunde inte hämta information: ${e.message}")
                                        }
                                    }
                                },
                            ) { Text("Berätta om orten") }
                        }
                    }
                }
            }

            if (state.stories.isEmpty()) {
                item {
                    Text(
                        "Här visas orterna du passerar, med det som berättades.",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(8.dp),
                    )
                }
            }
            items(state.stories, key = { it.place.id + it.createdAt }) { story ->
                StoryCard(story, narrator)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun SettingsCard(narrator: Narrator, voices: List<se.reseberattaren.service.VoiceOption>) {
    val context = LocalContext.current
    val settings by Settings.state.collectAsStateWithLifecycle()
    var voiceMenu by remember { mutableStateOf(false) }

    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SwitchRow("Ta med små orter och byar", settings.includeSmallPlaces) { v ->
                Settings.update { it.copy(includeSmallPlaces = v) }
            }

            Spacer(Modifier.padding(4.dp))
            Text("Berättarröst", fontWeight = FontWeight.Bold)
            SwitchRow("Sportkommentatorstil", settings.commentator) { on ->
                Settings.update { s ->
                    if (on) {
                        // Mörk, manlig röst i lite högre tempo och livligare formuleringar.
                        val male = voices.firstOrNull { it.gender == "Man" && it.offline }
                            ?: voices.firstOrNull { it.gender == "Man" }
                        s.copy(commentator = true, pitch = 0.8f, speechRate = 1.15f, voiceName = male?.name ?: s.voiceName)
                    } else {
                        s.copy(commentator = false, pitch = 1.0f, speechRate = 1.0f)
                    }
                }
                narrator.preview()
            }
            val selectedLabel = voices.firstOrNull { it.name == settings.voiceName }?.label ?: "Standardröst"
            ExposedDropdownMenuBox(expanded = voiceMenu, onExpandedChange = { voiceMenu = it }) {
                OutlinedTextField(
                    value = selectedLabel,
                    onValueChange = {},
                    readOnly = true,
                    label = { Text("Röst") },
                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = voiceMenu) },
                    modifier = Modifier.menuAnchor().fillMaxWidth(),
                )
                ExposedDropdownMenu(expanded = voiceMenu, onDismissRequest = { voiceMenu = false }) {
                    DropdownMenuItem(text = { Text("Standardröst") }, onClick = {
                        Settings.update { it.copy(voiceName = null) }
                        voiceMenu = false
                    })
                    voices.forEach { v ->
                        DropdownMenuItem(text = { Text(v.label) }, onClick = {
                            Settings.update { it.copy(voiceName = v.name) }
                            voiceMenu = false
                            narrator.preview()
                        })
                    }
                }
            }
            if (voices.isEmpty()) {
                Text("Inga svenska röster hittades. Installera svenska under Text till tal.",
                    style = MaterialTheme.typography.bodySmall)
            }
            LabeledSlider("Röstläge", "Mörkare", "Ljusare", settings.pitch, 0.6f..1.6f) { v ->
                Settings.update { it.copy(pitch = v) }
            }
            LabeledSlider("Taltempo", "Långsamt", "Snabbt", settings.speechRate, 0.6f..1.6f) { v ->
                Settings.update { it.copy(speechRate = v) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { narrator.preview() }) { Text("Prova rösten") }
                OutlinedButton(onClick = {
                    try {
                        context.startActivity(Intent("com.android.settings.TTS_SETTINGS"))
                    } catch (e: ActivityNotFoundException) {
                        context.startActivity(Intent(android.provider.Settings.ACTION_SETTINGS))
                    }
                }) { Text("Fler röster") }
            }
            Text(
                "Vilka röster (kvinna, man m.m.) som finns beror på telefonens talsyntes. " +
                    "Fler svenska röster kan laddas ner via Fler röster. Röstläget gör vilken röst som helst mörkare eller ljusare.",
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

/** Hämtar senaste kända position (GPS i första hand) utan att starta resan. */
@android.annotation.SuppressLint("MissingPermission")
private fun lastKnownLocation(context: android.content.Context): android.location.Location? {
    val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
        PackageManager.PERMISSION_GRANTED ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) ==
        PackageManager.PERMISSION_GRANTED
    if (!granted) return null
    val lm = context.getSystemService(android.content.Context.LOCATION_SERVICE) as android.location.LocationManager
    return lm.getProviders(true)
        .mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }
        .maxByOrNull { it.time }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TopicsCard() {
    val settings by Settings.state.collectAsStateWithLifecycle()
    var expanded by remember { mutableStateOf(true) }
    fun setAll(level: Level) = Settings.update { s -> s.copy(levels = Topic.entries.associateWith { level }) }

    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Vad vill du höra om?", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                TextButton(onClick = { expanded = !expanded }) { Text(if (expanded) "Dölj" else "Visa") }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { setAll(Level.AV) }) { Text("Bara ortnamn") }
                OutlinedButton(onClick = { setAll(Level.KORT) }) { Text("Kort om allt") }
                OutlinedButton(onClick = { setAll(Level.MER) }) { Text("Utförligt om allt") }
            }
            if (expanded) {
                Topic.entries.forEach { topic ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(topic.label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                        Level.entries.forEach { level ->
                            FilterChip(
                                selected = settings.level(topic) == level,
                                onClick = { Settings.update { s -> s.copy(levels = s.levels + (topic to level)) } },
                                label = { Text(level.label) },
                                modifier = Modifier.padding(start = 4.dp),
                            )
                        }
                    }
                }
                Text(
                    "Ortens namn sägs alltid. Står Om orten på Av sägs bara namnet, och kommunen när du kommer in i en ny. " +
                        "Kommun och län upprepas inte så länge du är kvar i samma område.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

@Composable
fun NearbyCard(narrator: Narrator) {
    val context = LocalContext.current
    val state by TravelState.state.collectAsStateWithLifecycle()
    val settings by Settings.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()

    fun scan() {
        val gps = state.gps
        val (lat, lon) = when {
            gps != null -> gps.lat to gps.lon
            else -> lastKnownLocation(context)?.let { it.latitude to it.longitude }
        } ?: run {
            TravelState.setStatus("Ingen position ännu. Tryck på Starta resan så att GPS:en får en position.")
            return
        }
        TravelState.setNearbyLoading(true)
        scope.launch {
            try {
                val placesJob = async { Wikidata.nearbyPlaces(lat, lon, 15.0, limit = 15) }
                val sightsJob = async { runCatching { Wikidata.nearbySights(lat, lon, 20.0, limit = 12) }.getOrDefault(emptyList()) }
                val all = (placesJob.await() + sightsJob.await()).distinctBy { it.id }.map { p ->
                    if (p.lat == null || p.lon == null) p else {
                        val res = FloatArray(1)
                        android.location.Location.distanceBetween(lat, lon, p.lat, p.lon, res)
                        p.copy(distanceKm = res[0] / 1000.0)
                    }
                }.sortedBy { it.distanceKm ?: Double.MAX_VALUE }
                TravelState.setNearby(all)
                if (all.isEmpty()) TravelState.setStatus("Hittade inget i närheten.")
            } catch (e: Exception) {
                TravelState.setNearbyLoading(false)
                TravelState.setStatus("Kunde inte söka i närheten: ${e.message}")
            }
        }
    }

    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("I närheten", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                OutlinedButton(enabled = !state.nearbyLoading, onClick = { scan() }) {
                    Text(if (state.nearbyLoading) "Söker…" else "Vad finns här?")
                }
            }
            if (state.nearby.isEmpty()) {
                Text("Orter och sevärdheter inom ett par mil visas här. Tryck på en för att höra om den.",
                    style = MaterialTheme.typography.bodySmall)
            }
            state.nearby.take(15).forEach { p ->
                val kind = if (p.isSight) (p.description ?: "sevärdhet") else "ort"
                val dist = p.distanceKm?.let { String.format(Locale("sv"), "%.1f km", it) } ?: ""
                TextButton(
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        scope.launch {
                            try {
                                TravelState.setStatus("Hämtar fakta om ${p.name}…")
                                val story = StoryBuilder.build(p)
                                TravelState.addStory(story)
                                TravelState.setStatus("Berättar om ${p.name}.")
                                narrator.stop()
                                narrator.speak(story.fullText)
                            } catch (e: Exception) {
                                TravelState.setStatus("Kunde inte hämta information: ${e.message}")
                            }
                        }
                    },
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(p.name, style = MaterialTheme.typography.bodyLarge)
                        Text(kind, style = MaterialTheme.typography.bodySmall, maxLines = 1)
                    }
                    Text(dist, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

@Composable
fun RouteCard() {
    val route by RoutePlanner.route.collectAsStateWithLifecycle()
    val settings by Settings.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var expanded by remember { mutableStateOf(false) }
    var from by remember { mutableStateOf("") }
    var to by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var job by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }

    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Planerad rutt (valfritt)", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                TextButton(onClick = { expanded = !expanded }) { Text(if (expanded) "Dölj" else "Visa") }
            }
            if (!expanded) {
                route?.let { Text("${it.from.name} → ${it.to.name}: ${it.places.size} orter längs vägen",
                    style = MaterialTheme.typography.bodySmall) }
                return@Column
            }
            Text(
                "Appen fungerar utan rutt. Anger du en rutt ser du orterna längs vägen i förväg " +
                    "och berättelserna laddas ner innan du åker, bra där täckningen är dålig.",
                style = MaterialTheme.typography.bodySmall,
            )
            OutlinedTextField(from, { from = it }, label = { Text("Från") }, singleLine = true,
                modifier = Modifier.fillMaxWidth())
            OutlinedTextField(to, { to = it }, label = { Text("Till") }, singleLine = true,
                modifier = Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    enabled = from.isNotBlank() && to.isNotBlank() && job?.isActive != true,
                    onClick = {
                        error = null
                        job = scope.launch {
                            try {
                                RoutePlanner.plan(from.trim(), to.trim())
                            } catch (e: kotlinx.coroutines.CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                error = e.message ?: "Kunde inte planera rutten."
                            }
                        }
                    },
                ) { Text("Planera rutt") }
                if (route != null) {
                    OutlinedButton(onClick = { job?.cancel(); RoutePlanner.clear() }) { Text("Ta bort rutt") }
                }
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            route?.let { r ->
                Text(
                    String.format(Locale("sv"), "%s → %s · %.0f km · ca %d h %d min",
                        r.from.name, r.to.name, r.distanceKm, (r.durationMin / 60).toInt(), (r.durationMin % 60).toInt()),
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (!r.done) LinearProgressIndicator(progress = { r.progress }, modifier = Modifier.fillMaxWidth())
                Text(
                    if (r.places.isEmpty()) "Letar orter längs vägen…"
                    else "Orter längs vägen: " + r.places.joinToString(", ") { it.name },
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun LabeledSlider(
    title: String, low: String, high: String, value: Float,
    range: ClosedFloatingPointRange<Float>, onChange: (Float) -> Unit,
) {
    Column {
        Text(title, style = MaterialTheme.typography.bodyMedium)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(low, style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.width(8.dp))
            Slider(value = value, onValueChange = onChange, valueRange = range, modifier = Modifier.weight(1f))
            Spacer(Modifier.width(8.dp))
            Text(high, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
fun StoryCard(story: Story, narrator: Narrator) {
    val context = LocalContext.current
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val dist = story.place.distanceKm?.let { String.format(Locale("sv"), " · %.1f km bort", it) } ?: ""
            val pop = story.place.population?.let { " · %,d invånare".format(Locale("sv"), it) } ?: ""
            Text(story.place.name, style = MaterialTheme.typography.titleLarge)
            Text(dist.removePrefix(" · ") + pop.let { if (dist.isEmpty()) it.removePrefix(" · ") else it },
                style = MaterialTheme.typography.bodySmall)
            story.segments.forEach { seg ->
                seg.topic?.let { Text(it.label, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelLarge) }
                Text(seg.text, style = MaterialTheme.typography.bodyMedium)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { narrator.stop(); narrator.speak(story.fullText) }) { Text("Läs upp igen") }
                story.place.wikipediaUrl?.let { url ->
                    TextButton(onClick = {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                    }) { Text("Wikipedia") }
                }
            }
            Text("Källa: Wikipedia och Wikidata (CC BY-SA / CC0)", style = MaterialTheme.typography.labelSmall)
        }
    }
}
