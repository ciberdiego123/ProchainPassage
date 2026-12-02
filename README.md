# Prochain Passage

Android app (Kotlin + Compose) showing next departures for metro, RER, Transilien, tram and bus in Île-de-France.

## Live data
1. Create an account and API key on https://prim.iledefrance-mobilites.fr
2. Put it in `local.properties` (git-ignored): `PRIM_API_KEY=...`
3. Rebuild. Without a key the app shows clearly labelled sample data.

## Build (PowerShell, JDK 17)
    $env:JAVA_HOME = "C:\Program Files\Java\jdk-17"
    .\gradlew.bat testDebugUnitTest assembleDebug
    & "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe" install -r app\build\outputs\apk\debug\app-debug.apk

## Station list
`python -I tools/build_stations.py` regenerates `app/src/main/assets/stations.json` from open data (no key needed).

## Before a public release
- Put a caching proxy in front of PRIM and change `PRIM_BASE_URL`; never ship the key in the APK.
- Check the PRIM terms of use and the ODbL attribution / share-alike terms.
- Don't use RATP, SNCF or IDFM logos without permission.

## Favourites widget
Shows the latest time to leave for up to 4 favourites. It calls PRIM hourly, when tapped (↻) and when favourites change;
in between it moves to the next departure already fetched, without using the API quota.

## Walking time
Always automatic: straight-line distance x 1.3 at 80 m/min, rounded up, plus a fixed 2 min margin. Refreshed every minute
while the app is open and computed on the phone. No advice is shown if the location is worse than ±300 m or the walk exceeds 60 min.
The widget has no background location: it uses the walk estimated the last time the app was open.

## Code licence
MIT, see [LICENSE](LICENSE). It does not cover the station data below.

## Data licence
`app/src/main/assets/stations.json` is derived from Île-de-France Mobilités open data (https://data.iledefrance-mobilites.fr):
- `arrets-lignes` and `referentiel-des-lignes`, under the Open Database License (ODbL)
- `relations`, `zones-d-arrets` and `zones-de-correspondance`, under Licence Ouverte v2.0 (Etalab)

That derived file is made available under the ODbL: https://opendatacommons.org/licenses/odbl/1-0/

Unofficial project, not affiliated with Île-de-France Mobilités, RATP or SNCF.
