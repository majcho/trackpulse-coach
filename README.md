# TrackPulse Coach

Web-BLE Progressive Web App (PWA) für das parallele Herzfrequenz-Tracking, die 400m-Bahn-Zeitnahme und den automatisierten Speicher-Import von **Sportstech sPulse (Chileaf CL831)** Pulsmessern – inklusive direkter Synchronisation mit **Google Sheets** und **Google Drive**.

**Live-App (Chrome / Android / Desktop):**  
https://majcho.github.io/trackpulse-coach/

---

## Funktionsübersicht

### 1. Live-Monitoring & 400m-Bahn-Stoppuhr
* **Multi-Sensor Web-BLE:** Parallele Verbindung von bis zu **10 BLE-Pulssensoren** (Standard Heart Rate Service `0x180D` & Battery Service `0x180F`), inklusive Wiederverbinden bekannter Sensoren.
* **Herzfrequenz-Zonen:** Echtzeit-Anzeige von BPM, Zonen (`Z1–Z5`), Ø/Max-Puls und Akkustand pro Athlet.
* **400m-Stoppuhr:** Massenstart, Einzelstart und Auto-Versatz, Distanz-Presets (`200 m`, `400 m`, `800 m`, `1000 m` oder frei wählbar), Split-Erfassung (einzeln & für alle) sowie direkter Speicherung in der Historie.
* **Darstellung & Test:** Umschaltbar zwischen **Dark Mode** und **Sonnenlicht-Modus** für den Einsatz auf der Laufbahn; integrierter **Demo-Modus** mit 3 Läufern.

### 2. BLE GATT-Diagnose & Chileaf CL831 Speicher-Import
* **GATT-Diagnose-Modal:** Liest Standard- und Chileaf-Dienste (`aae28f00-71b5-42a1-8c3c-f9cf6ac969d0`, TX `aae28f01`, RX `aae28f02`) aus und erzeugt einen kopierbaren Diagnose-Bericht.
* **CL831-Speicherabfrage (Read-Only):**
  * `0x21` – Liste gespeicherter Einheiten-Zeitstempel
  * `0x16` – 7-Tage-Übersicht
  * `0x24` – RR/HRV-Abfrage
  * `0x08` – Aktuelle UTC-Uhrzeit an den Sensor senden
  * `0x22` / `0x23` – Abruf und Dekodierung der 1-Hz-Pulsverläufe (inkl. `0x15`-Heartbeat-Filter)
* **Log-Paste-Importer:** Kopierte CL831-Diagnose-Logs können im Tab **Historie** direkt eingefügt, gegen Google Sheets abgeglichen und importiert werden.

### 3. Google Sheets Direkt-Sync & Google Drive Rohdaten-Archiv
Die App arbeitet nach einer **speichersparenden 2-Ebenen-Architektur** für die Master-Tabelle **`TrackPulseCoach`**:
1. **Google Sheets (1 Zeile pro Einheit):** Speichert kompakte Tages-/Trainings-KPIs ab Zeile 12 in eigenen Sensor-Tabs (`sPulse06261847`, `sPulse06260291`, `sPulse06261825`) und aggregiert sie im Blatt **`Übersicht`**.
2. **Google Drive (1-Hz-Rohdaten-CSV):** Archiviert sekundengenaue Pulsverläufe automatisch im Ordner `TrackPulseCoach/<Sensor>/` im Format:
   ```text
   YYYY-MM-DD_HH-MM_<Sensor>_<AthletenName>.csv
   ```

* **Automatischer Live-Abruf beim Start (`doGet`):** Lädt beim Öffnen der App automatisch vorhandene Einheiten und Athleten-Zuordnungen aus Google Sheets, markiert vollständige Einträge als `✅ In Sheets` und erkennt leere `0x21`-Platzhalter als `🔄 In Sheets (leer – Update senden)`.
* **Direkt-Übertragung (`doPost`):** Sendet neue Einheiten per Klick auf **„🚀 Direkt an Google Sheets senden“** direkt in die passenden Sensor-Tabs, aktualisiert leere `0x21`-Zeilen und legt die 1-Hz-CSVs in Google Drive ab.
* **Qualitätsfilter (Standard: aktiv):** Ignoriert beim Import und beim Export automatisch Kurztests mit **Dauer < 1 Minute (< 60 s / < 60 Messpunkte)** sowie Einheiten mit **Ø Puls ≤ 100 BPM**.
* **Fallback-Exporte:** TSV-Kopie für die Zwischenablage (mit 3-Stufen-Fallback, direkt ab Zelle `A12` einfügbar) sowie CSV-Download pro Sensor oder gesammelt.

### 4. Athleten-Profile, Sensor-Zuordnung & Backup
* Verwaltung von Athleten-Profilen (Name, Max-HF, Ruhe-HF, Notiz).
* Automatische oder manuelle Zuordnung der letzten 3 Athleten-Profile auf die Sensoren **`sPulse06261847`**, **`sPulse06260291`** und **`sPulse06261825`**.
* Vollständiger **JSON-Export & -Import** aller Profile, Sensor-Zuordnungen, Einheiten und Abgleichsdaten.

---

## Projektstruktur

```text
trackpulse-coach/
├── index.html                    # Komplette Single-File Web-BLE PWA
├── README.md                     # Projektdokumentation
└── gh_upload_TrackPulseCoach.bat # Lokales Windows-Upload-Skript für GitHub Pages
```

---

## Einrichtung & Deployment

### Voraussetzungen
* **Browser mit Web-Bluetooth-Unterstützung:** Google Chrome (Android, Windows, macOS) oder Edge.
* **HTTPS:** Web Bluetooth funktioniert ausschließlich über HTTPS (z. B. GitHub Pages) oder `localhost`.

### Auf GitHub Pages aktualisieren
1. Aktuelle `index.html` (und ggf. `README.md`) im lokalen Projektordner speichern.
2. `gh_upload_TrackPulseCoach.bat` per Doppelklick ausführen und nach `[OK] Upload erfolgreich!` ca. 60 Sekunden warten.
3. App in Chrome öffnen (bei Bedarf mit Cache-Buster, z. B. `?v=15`).

### Google Apps Script (Direkt-Sync)
1. In der Google-Tabelle **TrackPulseCoach** unter **Erweiterungen → Apps Script** das Skript mit `doGet()` und `doPost()` einfügen.
2. Über **Bereitstellen → Bereitstellungen verwalten** als **Web-App** (*Ausführen als: Ich*, *Zugriff: Jeder*) bereitstellen und die Google-Sheets-/Drive-Freigabe bestätigen.
3. Die Web-App-URL wird **nicht** im Code gespeichert, sondern einmalig im Tab **Historie** eingetragen (bleibt lokal im Browser). Empfohlen mit geheimem Token: `https://script.google.com/macros/s/.../exec?token=DEIN_TOKEN`; das Skript prüft in `doGet`/`doPost` `e.parameter.token` und lehnt sonst ab.

---

## Spaltenformat (Google Sheets, 11 Spalten ab Zeile 12)

| Spalte | Feld | Hinweis |
| :--- | :--- | :--- |
| A | `Datum` | `TT.MM.JJJJ` |
| B | `Uhrzeit` | `HH:MM` |
| C | `Quelle` | z. B. `CL831 Speicher (0x22)` oder `TrackPulse Stoppuhr` |
| D | `Einheit / Titel` | Trainingsname |
| E | `Dauer` | `HH:MM:SS` |
| F | `Distanz (m)` | Optional (Stoppuhr) |
| G | `Ø Puls (BPM)` | Numerisch |
| H | `Max Puls (BPM)` | Numerisch |
| I | `Min Puls (BPM)` | Numerisch |
| J | `Messpunkte` | Anzahl 1-Hz-Werte |
| K | `Notizen` | Athlet, Splits & Pfad zur 1-Hz-CSV in Google Drive |
