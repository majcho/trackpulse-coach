# TrackPulse Coach

**TrackPulse Coach** ist eine leichtgewichtige, eigenständige Single-File-Web-App (Zero-Dependency) für das Lauf- und Bahntraining (400m-Bahn). Sie verbindet sich per **Web Bluetooth (BLE)** direkt mit Herzfrequenz-Sensoren wie dem **Sportstech sPulse** und läuft komplett lokal im Browser – gehostet über GitHub Pages.

- **Live-App:** [https://majcho.github.io/trackpulse-coach/](https://majcho.github.io/trackpulse-coach/)
- **Zielgerät:** Android-Smartphone (z. B. Samsung Galaxy S26 Ultra) mit **Google Chrome**
- **Ziel-Sensoren:** Sportstech sPulse (Chileaf-Plattform, BLE Heart Rate Service `0x180D`)

---

## Funktionsumfang

- **Live-Herzfrequenz & Zonen:** Gleichzeitige Anzeige von bis zu 10 Athleten mit automatischer Farb-Codierung der Herzfrequenzzonen (Z1–Z5) basierend auf individueller `HFmax` sowie Akkustand (`0x180F`).
- **400m-Bahn-Stoppuhr:**
  - **Startmodi:** Massenstart, Einzelstart (pro Kachel) und Auto-Versatz (mit Countdown).
  - **Splits & Ziel:** Konfigurierbare Gesamtdistanz (z. B. 200 m, 400 m, 800 m, 1000 m) und Split-Abschnitte (100 m / 200 m / 400 m) inkl. Pace-Berechnung (`/km`).
  - **Erholungspuls (HRR):** Automatische Messung des Pulses und Pulsabfalls nach **60 s** und **120 s** im Ziel.
- **Automatische Läufer ↔ Sensor-Zuordnung:** Bekannte BLE-Sensoren werden anhand ihrer Geräte-ID in `localStorage` (`trackpulse_profiles_v1`) gespeichert und beim erneuten Verbinden automatisch dem richtigen Athleten zugewiesen.
- **Trainingshistorie & JSON-Backup:** Speicherung abgeschlossener Einheiten in `localStorage` (`trackpulse_history_v1`) sowie vollständiger Export/Import aller Profile, Einheiten und Einstellungen als JSON-Datei.
- **Dark Mode & Sonnenlicht-Modus:** Umschaltbares High-Contrast-Theme für gute Ablesbarkeit im Stadion.
- **Integrierte BLE GATT-Diagnose:** Liest Standard- und herstellereigene Dienste (inkl. Chileaf/sPulse `aae28f00-71b5-42a1-8c3c-f9cf6ac969d0`) aus und erstellt einen kopierbaren Diagnose-Bericht.
- **Demo-Modus:** Simuliert 3 Läufer mit realistischen Live-Pulswerten zum Testen ohne Hardware.

---

## Technische Details

| Komponente | Beschreibung |
| :--- | :--- |
| **Architektur** | Einzelne `index.html` (HTML, CSS, Vanilla JS – keine externen Bibliotheken) |
| **Persistenz** | `localStorage` (`trackpulse_profiles_v1`, `trackpulse_history_v1`, `trackpulse_settings_v1`) |
| **BLE Standard-Dienste** | Heart Rate (`0x180D`), Battery (`0x180F`), Device Information (`0x180A`) |
| **BLE Custom-Dienst** | Chileaf / sPulse (`aae28f00-71b5-42a1-8c3c-f9cf6ac969d0`) |
| **Hosting** | GitHub Pages (Branch `main`) |

---

## Voraussetzungen für Web Bluetooth (Android)

1. **Browser:** Google Chrome auf Android (nicht Samsung Internet).
2. **System:** **Bluetooth** und **Standort (GPS)** müssen in Android aktiviert sein.
3. **Chrome-Berechtigungen:** Unter *Einstellungen → Apps → Chrome → Berechtigungen* müssen **Geräte in der Nähe** und **Standort** zugelassen sein.
4. **Sensor-Status:** Das Sportstech sPulse muss **blau blinken** (nicht mit einer anderen App wie *X-Fitness* oder direkt in den Android-Bluetooth-Einstellungen gekoppelt sein).

---

## Projektstruktur

```text
trackpulse-coach/
├── index.html          # Komplette Web-App (UI, Logik, BLE, GATT-Diagnose)
├── README.md           # Projektübersicht & Dokumentation
└── WORKFLOW.md         # Checkliste für Upload, Deployment & BLE-Prüfung
```