# Automatische Veröffentlichung

Jeder Push auf `main` führt Unit-Tests und Release-Lint aus, baut ein signiertes
Android App Bundle und veröffentlicht es anschließend vollständig im
Google-Play-Track `production`. Der Workflow erzeugt pro Lauf automatisch einen
höheren `versionCode`.

Erforderliche GitHub-Actions-Secrets:

- `RELEASE_KEYSTORE`: Base64-kodierter Upload-Keystore
- `KEY_STORE_PASSWORD`: Passwort des Keystores
- `ALIAS`: Alias des Upload-Schlüssels
- `KEY_PASSWORD`: Passwort des Upload-Schlüssels
- `SERVICE_ACCOUNT`: vollständiges JSON des Play-Console-Dienstkontos

Das Dienstkonto muss in der Google Play Console Zugriff auf
`de.byte_artist.quickmemoplus` und die Berechtigung zur Veröffentlichung in
Production besitzen.
