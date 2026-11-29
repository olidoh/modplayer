# modplayer über Managed Google Play / Intune verteilen

Jeder Push auf `main` baut ein signiertes APK und legt es als GitHub-Release `build-N` ab (Workflow `build.yml`,
versionCode = N). Der Workflow `release-intern.yml` lädt ein solches APK zu Managed Google Play hoch;
Intune verteilt es von dort auf die Geräte.

## Feste Werte – niemals ändern

| Was | Wert |
|---|---|
| Paketname | `de.olidoh.modplayer` |
| Signaturschlüssel | `modplayer-release.jks` (Sicherung in `HiDrive\Sync\Schluessel\modplayer`), Alias `modplayer`, CN=modplayer, gültig bis 2054 (eigener Schlüssel, **nicht** der von easyTDD) |
| Zertifikat SHA-256 | `71:26:E8:02:1F:8F:B0:62:37:EA:6E:9A:AC:9E:EA:40:5F:8B:5E:E0:4C:32:9F:15:3C:38:94:6F:B8:80:02:5C` |
| Play App Signing | **nicht einschalten** – sonst passen Play-Version und Direkt-APK nicht mehr zusammen |

Die Microsoft-Anmeldung nutzt die Redirect-URI `de.olidoh.modplayer://auth` und hängt nicht von der Signatur ab.

## Einmalige Einrichtung

1. **Erste Version von Hand in Intune anlegen:** Intune Admin Center › *Apps › Android › Hinzufügen* ›
   **Managed Google Play-App** › *Private Apps* (Schloss) › **+** › Titel `modplayer`, APK aus dem neuesten
   GitHub-Release hochladen › *Erstellen*. Nach einigen Minuten bis zu einer Stunde: App auswählen › **Genehmigen**,
   in Intune **Synchronisieren** und unter *Zuweisungen* Gruppen zuweisen (Erforderlich oder Verfügbar).
2. **Dienstkonto berechtigen:** In der Play Console desselben Entwicklerkontos wie easyTDD unter
   *Nutzer und Berechtigungen* dem Dienstkonto `play-upload@easytdd-publish.iam.gserviceaccount.com`
   Release-Rechte für modplayer geben (entfällt, wenn es kontoweite Rechte hat).
3. **GitHub-Secret** im Repo modplayer anlegen (*Settings › Secrets and variables › Actions*):
   `PLAY_SERVICE_ACCOUNT_JSON` = kompletter Inhalt der JSON-Datei dieses Dienstkontos (dieselbe wie bei easyTDD).
   `SIGNING_KEYSTORE_BASE64` und `SIGNING_PASSWORD` sind bereits gesetzt.

## Neue Version verteilen

- **Claude / API:** `gh api -X POST repos/olidoh/modplayer/actions/workflows/release-intern.yml/dispatches -f ref=main -f 'inputs[upload]=true' -f 'inputs[track]=production'`
  (optional `-f 'inputs[build]=21'`, sonst der neueste Build).
- **Von Hand:** GitHub › Actions › *Release intern (Managed Google Play)* › **Run workflow**.

Der Workflow prüft Signatur und Paketname und bricht ab, wenn der versionCode nicht höher ist als bei Google Play.
Geräte erhalten das Update je nach Update-Richtlinie meist innerhalb eines Tages.

Bringt eine Version neue Berechtigungen mit und ist „Neue Berechtigungen automatisch genehmigen“ aus,
muss die App in Managed Google Play erneut **genehmigt** werden.

## Store-Eintrag

Texte, Symbol, Vorstellungsgrafik und Screenshots liegen im Ordner `play/`:

| Datei | Inhalt |
|---|---|
| `play/de-DE/titel.txt` | App-Name, max. 30 Zeichen |
| `play/de-DE/kurzbeschreibung.txt` | Kurzbeschreibung, max. 80 Zeichen |
| `play/de-DE/beschreibung.txt` | Vollständige Beschreibung, max. 4000 Zeichen |
| `play/en-US/…` | Englische Übersetzung (gleiche Dateinamen); eigene `feature-graphic.png` mit englischem Text. Deutsch ist Standardsprache. |
| `play/icon-512.png` | App-Symbol 512 × 512 |
| `play/feature-graphic.png` | Vorstellungsgrafik 1024 × 500 |
| `play/screenshots/telefon/` | Handy-Screenshots, 2 bis 8, alphabetisch sortiert |
| `play/screenshots/tablet7/`, `tablet10/` | optional, Tablet-Screenshots |

Ändern, pushen, dann Workflow `store-eintrag.yml` starten:

```
gh api -X POST repos/olidoh/modplayer/actions/workflows/store-eintrag.yml/dispatches -f ref=main -f 'inputs[hochladen]=true'
```

Ohne `hochladen=true` prüft der Workflow nur (Längen, Bildgrößen) und zeigt den aktuellen Eintrag bei Google Play.
Er ersetzt jeweils alle Bilder eines Typs. Eine neue App-Version ist dafür nicht nötig.
