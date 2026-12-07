# Reseberättaren

En Android-app som ger ett **livereferat** medan du reser. Den följer telefonens GPS
och berättar automatiskt, med talsyntes, om orterna du passerar:

- **Historia** – historiska händelser och ortens bakgrund
- **Sport** – klubbar, idrottsevenemang och idrottare från orten
- **Personligheter** – kända personer födda på orten
- **Matkultur** – lokal matkultur och specialiteter
- **Musik** – musiker och musikliv

Ingen rutt behövs: starta resan och lås skärmen. Vill du kan du ändå planera en rutt
(Från/Till) för att se orterna längs vägen i förväg och ladda ner berättelserna innan
du åker.

## Funktioner

- Förgrundstjänst som följer GPS:en även med skärmen låst
- Tittar lite framåt i färdriktningen och anpassar sökradien efter farten
- Väntar tills en berättelse är klar innan nästa ort tas, och upprepar inte orter
- Sänker volymen på musik medan den pratar
- Valbar berättarröst (de svenska röster som finns i telefonen, kvinna/man där
  talsyntesen anger det), röstläge (mörkare–ljusare) och taltempo
- Välj ämnen och kort eller utförlig berättelse
- "Prova hemifrån": skriv en ort och hör hur det låter
- Valfri planerad rutt med förhämtning av berättelser

## Datakällor

- [Wikidata](https://www.wikidata.org) (CC0): orter nära positionen, personer födda
  på orten, händelser, idrottsklubbar, lokala maträtter
- [Svenska Wikipedia](https://sv.wikipedia.org) (CC BY-SA): ingress och avsnitt om
  historia, sport, matkultur och musik
- [OSRM](https://project-osrm.org) / OpenStreetMap: vägrutt för planerad rutt

Ingen API-nyckel behövs.

## Webbversion för iPhone

Mappen `apple/` (Reseberättaren.apple) innehåller en webbversion med samma funktioner, som fungerar i Safari
på iPhone och kan läggas på hemskärmen (Dela → Lägg till på hemskärmen). Den
publiceras med GitHub Pages via `.github/workflows/pages.yml`.

Begränsning: på iPhone måste skärmen vara tänd och Safari öppen under resan
(appen håller skärmen tänd själv), eftersom webbsidor inte får använda GPS i bakgrunden.

## Bygga

Kräver Android Studio (Ladybug eller nyare) eller JDK 17 + Android SDK 35.

```
./gradlew assembleDebug
```

APK:n hamnar i `app/build/outputs/apk/debug/`. GitHub Actions-flödet i
`.github/workflows/build.yml` bygger APK:n automatiskt vid varje push.

## Struktur

- `service/TravelService.kt` – GPS-spårning och logik för när och om vilken ort det berättas
- `service/Narrator.kt` – talsyntes, röstval och ljudfokus
- `data/Wikidata.kt`, `data/Wikipedia.kt` – hämtning av fakta
- `data/StoryBuilder.kt` – sätter ihop berättelsen per ämne
- `data/RoutePlanner.kt` – valfri planerad rutt
- `ui/MainActivity.kt` – gränssnittet (Jetpack Compose)
