[Readme.md](https://github.com/user-attachments/files/35769757/Readme.md)
# TrackPulse Coach

**TrackPulse Coach** ist eine schlanke, direkt im Browser laufende Web-App für Trainerinnen und Trainer (speziell konzipiert für Mittelstreckengruppen auf der 400m-Bahn). Sie ermöglicht das gleichzeitige Auslesen von bis zu **10 Bluetooth-Herzfrequenzsensoren (BLE)** – wie z. B. den **Sportstech sPulse** Puls-Armbändern – ganz ohne App-Installation oder Benutzerkonto.

👉 **Live-App öffnen:** [https://majcho.github.io/trackpulse-coach/](https://majcho.github.io/trackpulse-coach/)

---

## Funktionen

* **Live-Gruppenansicht (bis zu 10 Athleten):** Große, farbcodierte Kacheln im Stil professioneller Team-Pulssysteme.
* **Herzfrequenzzonen (Z1–Z5):** Automatische Berechnung in Prozent der individuellen `HFmax` inklusive 60-Sekunden-Live-Sparkline.
* **400m-Bahn Auto-Reconnect:** Bricht das Bluetooth-Signal auf der Gegengeraden ab, versucht die App automatisch alle 3 Sekunden die Verbindung wiederherzustellen, sobald die Athleten wieder in Reichweite kommen.
* **Erholungspuls-Timer (60s / 120s):** Friert beim Zieleinlauf den Endpuls aller verbundenen Athleten ein und protokolliert automatisch den Erholungspuls sowie den Pulsabfall nach 60 (und optional 120) Sekunden.
* **Sonnenlicht-Modus:** Umschaltbarer High-Contrast-Modus für optimale Ablesbarkeit bei direkter Sonne am Bahnrand.
* **CSV-Export:** Alle erfassten Intervalle und Erholungspulse lassen sich mit einem Klick als Excel-kompatible CSV-Datei (`;` getrennt, UTF-8) herunterladen.
* **Demo-Modus:** Simuliert 3× Sportstech sPulse inkl. 400m-Signalabbruch und Erholungsabfall zum sofortigen Testen ohne Sensoren.
* **Lokale Profil-Speicherung:** Namen, Band-Nummern und `HFmax`-Werte werden lokal im Browser (`localStorage`) gespeichert.

---

## Voraussetzungen & Einrichtung

Da die App die **Web Bluetooth API** nutzt, sind folgende Voraussetzungen nötig:

* **Browser:** Google Chrome auf **Android** (z. B. Samsung Galaxy S26 Ultra), Windows, macOS oder ChromeOS. *(Hinweis: Safari auf iOS/iPadOS unterstützt aktuell kein Web Bluetooth.)*
* **HTTPS:** Durch das Hosting über GitHub Pages ist diese Voraussetzung automatisch erfüllt.
* **Berechtigungen:** Bluetooth sowie ggf. Standort / „Geräte in der Nähe“ müssen für Chrome erlaubt sein.

> **Wichtig:** Kopple die **Sportstech sPulse** Armbänder **nicht** in den allgemeinen Android-Bluetooth-Einstellungen, sondern verbinde sie immer direkt in der Web-App über **„+ BLE-Sensor verbinden“**.

### Tipp für den Bahnrand (Android / Samsung)
1. Öffne [https://majcho.github.io/trackpulse-coach/](https://majcho.github.io/trackpulse-coach/) in **Google Chrome**.
2. Tippe im Chrome-Menü (⋮) auf **„Zum Startbildschirm hinzufügen“**, um die App wie eine native Anwendung im Vollbild zu starten.
3. Stelle in den Android-Einstellungen unter *Apps → Chrome → Akku* den Wert auf **„Nicht eingeschränkt“**, damit Bluetooth im Hintergrund nicht getrennt wird.

---

## Kurzanleitung im Training

1. **Bänder nummerieren:** Klebe Nummern (z. B. `1`, `2`, `3`) auf die Sensoren.
2. **Nacheinander verbinden:** Schalte zuerst nur Band 1 ein, tippe auf **„+ BLE-Sensor verbinden“** und benenne den Athleten über das Stift-Symbol. Wiederhole dies für die weiteren Bänder.
3. **Erholungspuls messen:** Sobald die Gruppe das Intervall beendet, tippe auf **„Zieleinlauf / Pause starten“**. Die Athleten sollten die erste Minute der Trabpause im 10–15 m Radius um deinen Standort auslaufen.
4. **Auswerten:** Nach dem Training kannst du das komplette Protokoll über **„CSV-Export“** sichern.

---

## Datenschutz

TrackPulse Coach läuft **zu 100 % lokal im Browser**. Es werden keine Herzfrequenzdaten, Namen oder Protokolle an externe Server übertragen. Alle gespeicherten Athletenprofile und Trainingsprotokolle verbleiben ausschließlich im lokalen Speicher (`localStorage`) deines Endgeräts.
