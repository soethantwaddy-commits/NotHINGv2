# NotHING MeshLink

NotHING MeshLink is an offline-first Android Bluetooth text messenger. It is built with native Kotlin Android Views (not Jetpack Compose).

## Current release scope — Bluetooth first

- A large, tap-to-scan Radar on Home. Radar is idle until the user starts discovery.
- BLE discovery and advertising use the NotHING service identifier. The app does not display generic Bluetooth hardware names.
- A two-step NotHING identity handshake over paired Bluetooth Classic RFCOMM. The profile name is exchanged only after the remote app identity hello is accepted.
- Automatic connection after Android Bluetooth pairing completes.
- One active peer at a time, with a separate conversation history for each stable NotHING User ID.
- Text-only Chat UI: saved conversation history, message input, and Send. No image, file, voice, emoji-grid, or extra action rows in this release.
- Durable local message history and encrypted pending outbox stored in SQLite with Android Keystore-backed local encryption.
- Delivery acknowledgements, duplicate suppression, retry of unacknowledged messages, and foreground auto-reconnect to the last verified peer.
- Optional shared-key AES-GCM protection for message payloads. The same strong passphrase must be configured on both devices.
- Local Profile with a stable User ID, separate Mesh Node ID, display name, and bio.
- Dark, Light, and System theme choices; Myanmar and English (UK) UI labels.
- Persistent Home / Chats / Profile / Settings bottom navigation.
- Opt-in message and connection notifications. Notification permission is requested only when the user enables notifications.
- A single approved monochrome N-in-circle NotHING launcher and in-app logo.

Wi-Fi Direct, mesh relaying, image/file transfer, and voice messaging are deliberately disabled in this Bluetooth-first release.

## Privacy and permissions

- Android 12+: Nearby Devices permissions for Bluetooth Scan and Connect, plus optional Advertise when Radar is first used. If Advertise is denied, scanning continues but this phone is not discoverable.
- Android 11 and earlier: location permission is required by Android for Bluetooth discovery.
- Android 13+: notification permission is requested only when message/connection notifications are enabled. Background connection is separately opt-in and uses Android's required foreground-service notification; the foreground-service manifest permission is not a runtime permission.
- No camera, microphone, contacts, photo-library, broad file access, Wi-Fi, or Internet permission is required for the current text-only feature set.
- Radar scanning and advertising run only while the user has started Radar discovery; there is no separate Nearby Visibility toggle. Leaving Home or pausing the app stops discovery.

## Known limitations

- An optional **Keep Bluetooth active in background** setting starts a silent foreground service for an active verified RFCOMM session. Automatic reconnect still runs only while the app is foregrounded. Force-stop, task removal, or aggressive OEM battery management can still terminate the session.
- Real two-device testing is still required for BLE discovery, pairing, RFCOMM stability, message retries, notification behavior, and battery use.
- The optional shared key is configured manually. There is no automatic public-key exchange or key-fingerprint confirmation.
- Without a shared key, the app handshake runs over Android's paired secure RFCOMM connection; it is not a separate end-to-end public-key identity system.
- Only one peer can be actively connected at a time.
- When the user enables background connection, the foreground Bluetooth service displays a persistent, silent system notification while a peer is connected.
- Custom sound effects are intentionally not integrated yet. They are scheduled after the complete app has passed the final build and device verification stage.
- CI compilation and unit tests do not prove real-device Bluetooth behavior.

## Build and verification

- Android module: `app`
- Application ID: `com.nothing.meshlink`
- Native Kotlin Views
- JDK 17, compile SDK 35, min SDK 26, target SDK 32
- GitHub Actions workflow: `.github/workflows/android.yml`
- Workflow runs `gradle testDebugUnitTest` and `gradle assembleDebug`, then uploads the `NotHING-APK` artifact.

Do not treat the app as field-tested until the two-phone checklist in [DEVICE_TEST_PLAN.md](docs/DEVICE_TEST_PLAN.md) has been completed.

## Connect two phones

1. Install the same NotHING build on both phones.
2. Enable Bluetooth on both phones.
3. Open Home on both phones and tap Radar to start discovery.
4. Grant the Bluetooth permissions requested by Android. If Android asks to pair, confirm the pairing prompt.
5. After the NotHING identity exchange succeeds, the other user's display name appears and the app connects automatically.
6. Open Chats and send text. Messages are saved locally; messages waiting for the previous peer remain queued until that peer reconnects.

If Nearby Visibility is disabled, the phone can scan but other phones will not discover it.

## Message encryption

Open **Settings → Privacy & Security** and set the same strong passphrase (at least 12 characters) on both phones before sending messages. If either device cannot decrypt the peer's shared-key handshake or message, the message is rejected rather than silently downgraded.

## Project structure

- `MainActivity.kt`: app lifecycle, screens, navigation, Bluetooth Classic connection flow, and message interaction.
- `NearbyBluetooth.kt`: BLE service advertising and discovery.
- `RadarView.kt`: custom Radar drawing and scan/connection states.
- `PeerHandshake.kt`: stable local profile identity and NotHING identity/profile exchange.
- `Engine.kt`: theme helpers, local encrypted storage, chat history, durable outbox, acknowledgements, and message payload codec.
- `core/mesh/MeshHelper.kt`: bounded packet envelope and duplicate suppression; multi-hop relay is disabled in this release.
- `core/security/MessageCrypto.kt`: optional shared-key message encryption.
- `.github/workflows/android.yml`: automated unit tests and debug APK build.
