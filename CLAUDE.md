# Hinweise für Claude

Android-App „modplayer“ (Kotlin, Paket `de.olidoh.modplayer`): Musikplayer für Musik auf OneDrive (Microsoft Graph), Playlists mit Offline-Schalter, „Mag ich“, Internetradio über radio-browser.info.
Vorbild für Stil und Aufbau der anderen Apps.

- Lokal liegt der Klon in `HiDrive\Sync\Android\modplayer`, der Schlüssel in `HiDrive\Sync\Schluessel\modplayer`.
- Veröffentlichung intern (Intune / Managed Google Play): `docs/Veroeffentlichung.md`, Workflow `release-intern.yml`. Tags und Releases legt der Workflow an.
- Store-Eintrag (Texte, Symbol, Grafik, Screenshots) liegt in `play/` und geht per Workflow `store-eintrag.yml` zu Google Play.
- Öffentliche Play-Store-Variante läuft als eigene App `de.olidoh.modplayer.app` (Play App Signing durch Google) – nicht mit der internen App verwechseln.
- Niemals ändern: `applicationId`, `signingConfigs`, `PACKAGE_NAME` und `EXPECTED_CERT_SHA256` im Workflow, Umleitungs-URI `de.olidoh.modplayer://auth`.
- Die Microsoft-Client-ID steht in `app/build.gradle.kts` (überschreibbar per GitHub-Variable `MS_CLIENT_ID`); nicht ändern.
- Niemals lesen, ausgeben oder committen: `keystore.properties`, `*.jks`, Dienstkonto-JSON. Das Repo ist öffentlich.
- Schlägt die Signaturprüfung fehl: abbrechen und dem Nutzer melden, nichts „reparieren“. Play App Signing für die interne App nicht einschalten.
- `gh workflow run` geht nicht (GraphQL gesperrt), REST nutzen.
