# modplayer

Eigener Android-Musikplayer für Musik auf OneDrive.

## Funktionen (Version 0.1)

- **OneDrive**: Anmeldung mit dem Microsoft-Konto, Musikordner wählen, Bibliothek einlesen (Titel, Interpret, Album aus den OneDrive-Metadaten) und direkt streamen.
- **Bibliothek**: Titel, Interpreten, Alben, Suche, Zufallswiedergabe.
- **Playlists** als Kacheln auf dem Startbildschirm. Pro Playlist ein Schalter **„Offline verfügbar“**, der alle Titel aufs Gerät lädt (auf Wunsch nur im WLAN). Wird ein Titel entfernt oder der Schalter ausgeschaltet, wird der Speicher wieder freigegeben.
- **„Mag ich“**: automatische Playlist. Herz antippen fügt hinzu, nochmal antippen entfernt sofort. In der Playlist geht Entfernen auch per Wischen nach links, mit „Rückgängig“.
- **Internetradio**: Sender aus dem freien Verzeichnis radio-browser.info suchen (oder eigene Stream-URL) und als **Kachel** neben den Playlists ablegen. Ein Tipp auf die Kachel startet bzw. pausiert den Sender, lange drücken zum Umbenennen oder Entfernen. Der aktuelle Songtitel wird angezeigt, wenn der Sender ihn mitschickt.
- Wiedergabe im Hintergrund mit Sperrbildschirm-, Benachrichtigungs- und Bluetooth-Steuerung.

## Einmalige Einrichtung: Microsoft-App-Registrierung

Damit die App auf OneDrive zugreifen darf, braucht sie eine (kostenlose) App-ID von Microsoft.

1. Im [Microsoft Entra Admin Center](https://entra.microsoft.com) oder im [Azure-Portal](https://portal.azure.com) anmelden und **App-Registrierungen → Neue Registrierung** öffnen.
2. Name: `modplayer`.
3. Unterstützte Kontotypen: **„Konten in einem beliebigen Organisationsverzeichnis und persönliche Microsoft-Konten“**.
4. Umleitungs-URI: Plattform **„Öffentlicher Client/nativ (mobil und Desktop)“**, Wert `de.olidoh.modplayer://auth`.
5. **Registrieren** und die **Anwendungs-ID (Client-ID)** kopieren.
6. Optional unter **API-Berechtigungen**: Microsoft Graph, delegiert, `Files.Read`, `User.Read`, `offline_access`. (Sonst fragt die App beim ersten Anmelden danach.)

Die Client-ID der modplayer-Registrierung ist in `app/build.gradle.kts` fest eingebaut. Nutzer melden sich deshalb nur mit ihrem eigenen Microsoft-Konto an und müssen nichts eintragen. (Überschreibbar mit der GitHub-Variable `MS_CLIENT_ID`.)

## APK bekommen

Jeder Push auf `main` baut über GitHub Actions eine APK und veröffentlicht sie unter **Releases**. Die APK auf dem Handy herunterladen und installieren (Installation aus unbekannten Quellen erlauben).

Damit Updates sich über die alte Version installieren lassen, muss jede APK mit demselben Schlüssel signiert sein. Dafür zwei Repository-Secrets anlegen:

- `SIGNING_KEYSTORE_BASE64`: der Keystore als Base64
- `SIGNING_PASSWORD`: das Passwort (Schlüssel-Alias `modplayer`)

Ohne diese Secrets wird mit einem wechselnden Debug-Schlüssel signiert, und vor jedem Update muss die alte Version deinstalliert werden.

## Technik

Kotlin, Jetpack Compose (Material 3), Media3/ExoPlayer, Room, WorkManager, AppAuth (OAuth 2.0 mit PKCE), OkHttp, Microsoft Graph, radio-browser.info.

Lokal bauen: `./gradlew assembleDebug` (Android SDK nötig).
