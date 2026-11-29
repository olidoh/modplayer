"""Pflegt den Store-Eintrag (de-DE) ueber die Google Play Developer API.

Quelle ist der Ordner play/ im Repo:
  play/de-DE/titel.txt            App-Name (max. 30 Zeichen)
  play/de-DE/kurzbeschreibung.txt Kurzbeschreibung (max. 80)
  play/de-DE/beschreibung.txt     Vollstaendige Beschreibung (max. 4000)
  play/icon-512.png               App-Symbol 512 x 512
  play/feature-graphic.png        Vorstellungsgrafik 1024 x 500
  play/screenshots/telefon/*.png  Handy-Screenshots (2 bis 8, alphabetisch sortiert)
  play/screenshots/tablet7/*.png  optional, 7-Zoll-Tablet
  play/screenshots/tablet10/*.png optional, 10-Zoll-Tablet

Ohne --hochladen wird nur geprueft und der aktuelle Eintrag bei Google Play angezeigt; nichts wird geaendert.
Anmeldung: Dienstkonto-JSON in der Umgebungsvariable PLAY_SERVICE_ACCOUNT_JSON (GitHub-Secret).
"""
import argparse
import json
import os
import pathlib
import sys

SCOPE = "https://www.googleapis.com/auth/androidpublisher"
SPRACHE = "de-DE"
GRENZEN = {"titel.txt": 30, "kurzbeschreibung.txt": 80, "beschreibung.txt": 4000}
BILDER = [  # (Ordner/Datei, imageType, Groesse oder None, min, max)
    ("icon-512.png", "icon", (512, 512), 1, 1),
    ("feature-graphic.png", "featureGraphic", (1024, 500), 1, 1),
    ("screenshots/telefon", "phoneScreenshots", None, 2, 8),
    ("screenshots/tablet7", "sevenInchScreenshots", None, 0, 8),
    ("screenshots/tablet10", "tenInchScreenshots", None, 0, 8),
]


def lesen(ordner):
    fehler, texte = [], {}
    for datei, grenze in GRENZEN.items():
        p = ordner / SPRACHE / datei
        if not p.is_file():
            fehler.append(f"{p} fehlt")
            continue
        t = p.read_text(encoding="utf-8").strip()
        texte[datei] = t
        print(f"{datei:22} {len(t):4}/{grenze}")
        if not t or len(t) > grenze:
            fehler.append(f"{datei}: {len(t)} Zeichen, erlaubt 1 bis {grenze}")

    from PIL import Image
    bilder = []
    for name, typ, groesse, mind, maxi in BILDER:
        p = ordner / name
        dateien = sorted(x for x in p.iterdir() if x.suffix.lower() in (".png", ".jpg", ".jpeg")) if p.is_dir() \
            else ([p] if p.is_file() else [])
        if len(dateien) < mind:
            if typ == "phoneScreenshots":
                print(f"HINWEIS: {name}: {len(dateien)} Screenshots, Google verlangt mindestens {mind}. Werden ausgelassen.")
                continue
            fehler.append(f"{name}: {len(dateien)} Dateien, mindestens {mind} noetig")
            continue
        if len(dateien) > maxi:
            fehler.append(f"{name}: {len(dateien)} Dateien, hoechstens {maxi} erlaubt")
        for d in dateien:
            with Image.open(d) as im:
                b, h = im.size
            if d.stat().st_size > 8 * 1024 * 1024 or (typ == "icon" and d.stat().st_size > 1024 * 1024):
                fehler.append(f"{d}: Datei zu gross")
            if groesse and (b, h) != groesse:
                fehler.append(f"{d}: {b}x{h}, verlangt {groesse[0]}x{groesse[1]}")
            if not groesse and (min(b, h) < 320 or max(b, h) > 3840 or max(b, h) > 2 * min(b, h)):
                fehler.append(f"{d}: {b}x{h} – Screenshots 320 bis 3840 px, Seitenverhaeltnis hoechstens 2:1")
            print(f"{typ:22} {d.name} {b}x{h}")
        if dateien:
            bilder.append((typ, dateien))
    return texte, bilder, fehler


def main():
    p = argparse.ArgumentParser()
    p.add_argument("--package", required=True)
    p.add_argument("--ordner", default="play")
    p.add_argument("--hochladen", action="store_true")
    a = p.parse_args()

    texte, bilder, fehler = lesen(pathlib.Path(a.ordner))
    if fehler:
        for f in fehler:
            print(f"::error::{f}")
        sys.exit(1)

    from google.oauth2 import service_account
    from googleapiclient.discovery import build
    from googleapiclient.errors import HttpError
    from googleapiclient.http import MediaFileUpload

    info = json.loads(os.environ["PLAY_SERVICE_ACCOUNT_JSON"])
    creds = service_account.Credentials.from_service_account_info(info, scopes=[SCOPE])
    edits = build("androidpublisher", "v3", credentials=creds, cache_discovery=False).edits()
    edit_id = edits.insert(packageName=a.package, body={}).execute()["id"]
    try:
        try:
            alt = edits.listings().get(packageName=a.package, editId=edit_id, language=SPRACHE).execute()
        except HttpError:
            alt = {}
        print(f"\nBisher bei Google Play ({SPRACHE}): Titel '{alt.get('title', '')}', "
              f"Kurz {len(alt.get('shortDescription', ''))} Zeichen, Beschreibung {len(alt.get('fullDescription', ''))} Zeichen")
        standard = edits.details().get(packageName=a.package, editId=edit_id).execute().get("defaultLanguage")
        sprachen = [l.get("language") for l in
                    edits.listings().list(packageName=a.package, editId=edit_id).execute().get("listings", [])]
        print(f"Standardsprache: {standard}, vorhandene Eintraege: {', '.join(sprachen) or 'keine'}")
        for typ, _ in bilder:
            try:
                n = len(edits.images().list(packageName=a.package, editId=edit_id, language=SPRACHE,
                                            imageType=typ).execute().get("images", []))
            except HttpError:
                n = 0  # noch kein Eintrag in dieser Sprache
            print(f"Bisher {typ}: {n}")

        if not a.hochladen:
            print("\nNur geprueft, nichts geaendert. Zum Uebernehmen mit hochladen=true starten.")
            edits.delete(packageName=a.package, editId=edit_id).execute()
            return

        edits.listings().update(packageName=a.package, editId=edit_id, language=SPRACHE, body={
            "language": SPRACHE,
            "title": texte["titel.txt"],
            "shortDescription": texte["kurzbeschreibung.txt"],
            "fullDescription": texte["beschreibung.txt"],
        }).execute()
        print("Texte gesetzt")
        if standard != SPRACHE:
            edits.details().patch(packageName=a.package, editId=edit_id, body={"defaultLanguage": SPRACHE}).execute()
            print(f"Standardsprache von {standard} auf {SPRACHE} umgestellt")
        for typ, dateien in bilder:
            edits.images().deleteall(packageName=a.package, editId=edit_id, language=SPRACHE, imageType=typ).execute()
            for d in dateien:
                mime = "image/png" if d.suffix.lower() == ".png" else "image/jpeg"
                edits.images().upload(packageName=a.package, editId=edit_id, language=SPRACHE, imageType=typ,
                                      media_body=MediaFileUpload(str(d), mimetype=mime)).execute()
            print(f"{typ}: {len(dateien)} hochgeladen")

        try:
            edits.commit(packageName=a.package, editId=edit_id).execute()
        except HttpError as e:
            if "changesNotSentForReview" not in str(e):
                raise
            edits.commit(packageName=a.package, editId=edit_id, changesNotSentForReview=True).execute()
            print("HINWEIS: Aenderungen gespeichert, aber nicht automatisch zur Pruefung gesendet "
                  "(Play Console › Veroeffentlichungsuebersicht).")
        print("Store-Eintrag uebernommen.")
    except Exception:
        try:
            edits.delete(packageName=a.package, editId=edit_id).execute()
        except Exception:
            pass
        raise


if __name__ == "__main__":
    main()
