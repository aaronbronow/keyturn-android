# Keyturn Android (`keyturn-android`)

Native Android client for **Keyturn** built with **Kotlin**, **Jetpack Compose**, and **Material 3**.

## Planned Capabilities

- **Guest Lock Pass:** Create or join a two-person carried lock, display rotating 10-digit `(XXX) XXX-XXXX` numbers and scannable QR codes synced to 30-second TOTP windows.
- **Booth / Partner Pairing:** Scan lobby and partner invite QR codes directly via CameraX.
- **Switchboard Signaling:** Connect to the Keyturn switchboard (`keyturn-web`) over MQTT-over-WS (`/mqtt`) and WebRTC.

## Workspace Contract (`Makefile`)

```bash
make help    # Show available targets
make check   # Run unit tests (once Gradle project is initialized)
make build   # Assemble debug APK
make test    # Run Gradle unit tests
```
