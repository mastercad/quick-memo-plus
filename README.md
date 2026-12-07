[![Testing Workflow](https://github.com/mastercad/QuickMemoPlus/actions/workflows/testing.yaml/badge.svg)](https://github.com/mastercad/QuickMemoPlus/actions/workflows/testing.yaml) [![Deploy Workflow](https://github.com/mastercad/QuickMemoPlus/actions/workflows/deployment.yaml/badge.svg)](https://github.com/mastercad/QuickMemoPlus/actions/workflows/deployment.yaml)

QuickMemo Plus entstand, als mein LG Handy kaputt ging und ich daher diese Application seit dem sehr vermisste. Einfach zu bedienen und aufs nötigste reduziert.
Da es dieses Programm leider nur für LG Geräte gibt habe ich mir kurzer Hand mein eigenes Programm geschrieben um unterwegs meine Gedanken schnell und unkompliziert wieder festhalten zu können


## Android-End-to-End-Tests

Die GitHub-Prüfung startet pro Android-API einen Emulator. Die Matrix wird aus
`minSdkVersion` und `targetSdk` erzeugt und umfasst aktuell API 24 bis 37
sowie die zusätzlichen stabilen Systemimages 36.1, 37.1 und 37.2.
API 27 verwendet das AOSP-Image, weil für diese Version kein Google-APIs-Image
für x86_64 verfügbar ist. Die Tests bedienen die App per ADB und prüfen sichtbare
Bedienelemente, Androids Tastaturstatus und das gerenderte HTML im echten Editor.
Die Tests setzen zwischen den Fällen ausschließlich die App-Daten des separaten
Pakets `de.byte_artist.quickmemoplus.e2e` zurück.

Die Suite prüft Ersteinführung, leere und gespeicherte Notizen, Eingabefokus,
Tastatur, App-Neustart, Hintergrundwechsel und Drehung. In der Übersicht prüft
sie die Reihenfolge, die scrollbare Galerie, Suche, leere Suchergebnisse und
Löschen mit Bestätigen und Abbrechen. Im Editor prüft sie Rückgängig,
Wiederholen, Durchstreichen per Wischgeste und die Gegenbewegung. Die
Formatierungstests prüfen Textstile und Farben, alle sechs Überschriftsebenen,
Listen, Ausrichtung, Ein- und Ausrücken, Blockzitat, Trennlinie, Links und Bilder.

Lokal werden Linux, Node.js ab Version 22, das Android SDK mit Emulator und Command-Line Tools,
akzeptierte SDK-Lizenzen und Hardware-Virtualisierung benötigt. Mit
`ANDROID_HOME` oder dem SDK-Pfad aus `local.properties` funktionieren dieselben
Tests wie in GitHub Actions.

```bash
bash scripts/android-e2e-local.sh 35 functional  # Ein API-Level
bash scripts/android-e2e-local.sh all functional # Alle API-Level nacheinander
bash scripts/android-e2e-local.sh all all       # Funktions- und Regressionstests
```

Auf einem bereits gestarteten Emulator lässt sich auch ein einzelner Test ausführen.

```bash
./gradlew :app:assembleE2e
ANDROID_SERIAL=emulator-5554 E2E_FILTER=keyboard node scripts/android-e2e.mjs
```

`all` führt die Funktions- und Regressionstests aus. Für eine Veröffentlichung
den Workflow **Release QuickMemo+** auf `main` mit dem gewünschten Tag starten.
Nach erfolgreichem Build, Release-Lint und bestandener Android-Matrix erstellt
der Workflow das GitHub-Release und liefert das signierte App-Bundle samt
lokalisierten Versionshinweisen aus `whatsNew/` an Google Play Production aus.
Lokal lassen sich die Gruppen
mit `functional` oder `regressions` gezielt ausführen. Fehler führen zu einem
Exit-Code ungleich null und erzeugen einen Screenshot und das Emulator-Log.
Die Wiederherstellung nach Renderer-Ausfall wird ab API 26 geprüft.
Emulatoren decken die Android-API-Level ab. Herstellerspezifische Tastaturen,
Google-Backup und Geräteübertragung erfordern zusätzliche Testkonfigurationen.
