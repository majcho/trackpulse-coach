# TrackPulse Coach (Android)

Native Android-App (Kotlin & Jetpack Compose) für das parallele BLE-Herzfrequenz-Tracking, die 400m-Bahn-Zeitnahme, 2-Minuten-Ruhe-HRV-Messungen und den Speicher-Import von **Sportstech sPulse (Chileaf CL831)** Pulsmessern – inklusive direkter Synchronisation mit **Google Sheets** und **Google Drive**.

---

## Funktionsübersicht

### 1. Live-Monitoring & 400m-Bahn-Stoppuhr
* **Multi-Sensor Android BLE:** Parallele Verbindung von bis zu **10 BLE-Pulssensoren** (Heart Rate Service `0x180D`, Running Speed & Cadence `0x1814`, Battery `0x180F`, Device Info `0x180A`), inklusive Wiederverbinden bekannter Sensoren.
* **Herzfrequenz-Zonen:** Echtzeit-Anzeige von BPM, Zonen (`Z1–Z5`), Ø/Max-Puls, Schrittfrequenz (spm) und Akkustand pro Athlet.
* **400m-Stoppuhr:** Massenstart, Einzelstart und Auto-Versatz (3 s), Distanz-Presets (`200 m`, `400 m`, `800 m`, `1000 m` oder frei wählbar), Split-Erfassung (einzeln & für alle) sowie Speicherung in der Historie.
* **Ruhe-HRV (2 Min.):** Echtzeit-RR-Intervall-Aufzeichnung mit Artefaktfilter (300–2000 ms, ≤ 20 % Sprung), Berechnung von RMSSD, SDNN, pNN50 und Ø Ruhepuls.
* **Darstellung & Test:** Umschaltbar zwischen **Dark Mode** und kontrastreichem **Sonnenlicht-Modus**; integrierter **Demo-Modus** mit 3 Läufern.

### 2. BLE GATT-Diagnose & Chileaf CL831 Speicher-Import
* **GATT-Diagnose-Dialog:** Liest Standard- und Chileaf-Dienste (`aae28f00-71b5-42a1-8c3c-f9cf6ac969d0`, TX `aae28f01`, RX `aae28f02`) aus und erzeugt einen kopierbaren Diagnose-Bericht.
* **CL831-Speicherabfrage (Read-Only):** `0x21` (Zeitstempel-Liste), `0x16` (7-Tage-Übersicht), `0x24` (RR/HRV), `0x08` (UTC-Uhrzeit setzen), `0x22`/`0x23` (1-Hz-Pulsverläufe inkl. `0x15`-Heartbeat-Filter) sowie Ein-Klick-Workflow zum Auslesen, Importieren und Senden.
* **Log-Paste-Importer:** CL831-Diagnose-Logs können im Tab **Historie** eingefügt, gegen Google Sheets abgeglichen und importiert werden.

### 3. Google Sheets Direkt-Sync, Export & Backup
* **Automatischer Live-Abruf (`doGet`) & Direkt-Übertragung (`doPost`):** Über deine eigene Google Apps Script Web-App-URL (inkl. optionalem `?token=`).
* **Qualitätsfilter (Standard: aktiv):** Ignoriert Kurztests (< 60 s / < 60 Messpunkte) sowie Einheiten mit Ø Puls < 120 BPM.
* **Exporte & Backups:** 12-Spalten-TSV für die Zwischenablage, Semikolon-CSV-Export (pro Sensor oder gesammelt), RR-CSV-Export, Kalorienberechnung nach Keytel et al. (2005) sowie vollständiges JSON-Backup lokal und in Google Drive.

### 4. Athleten-Profile & Sensor-Zuordnung
* Verwaltung von Athleten-Profilen (Name, Max-HF, Ruhe-HF, Geschlecht, Gewicht, Alter, Notiz).
* Automatische oder manuelle Zuordnung der letzten 3 Profile auf `sPulse06261847`, `sPulse06260291` und `sPulse06261825`.
