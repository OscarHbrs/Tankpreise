# Tankpreise

Schlichte Android-App, die die aktuellen Spritpreise der Tankstellen in Deutschland auf einer Karte zeigt.

- Preis-Fähnchen von **grün (günstig)** bis **rot (teuer)**, relativ zum sichtbaren Kartenausschnitt
- Spritsorte oben wählen: Super E5, Super E10, Diesel
- Filter „Nur geöffnete“
- Tankstelle antippen → Details + **Route starten** (Google Maps Navigation)
- Liste der günstigsten im Ausschnitt und **Favoriten** (Stern)

## Installieren

Jeder Push auf `main` baut per GitHub Actions eine APK. Die neueste liegt unter
**Releases → Tankpreise.apk**. Auf dem Handy herunterladen und installieren
(„Installation aus unbekannten Quellen“ für den Browser erlauben).

## API-Key

Die Preise stammen von der Markttransparenzstelle für Kraftstoffe (MTS-K) über die
freie [Tankerkönig-API](https://creativecommons.tankerkoenig.de). Einen kostenlosen Key gibt es unter
<https://onboarding.tankerkoenig.de>. Er wird beim ersten Start in der App eingegeben
und nur lokal auf dem Gerät gespeichert.

Die API liefert pro Abfrage maximal 25 km Umkreis – die App lädt deshalb immer
den aktuellen Kartenausschnitt nach (ab Zoomstufe 9) und cacht ihn 5 Minuten.

## Quellen & Lizenzen

- Preisdaten: MTS-K via Tankerkönig, CC BY 4.0
- Karte: OpenFreeMap (MapLibre), © OpenMapTiles, © OpenStreetMap-Mitwirkende
