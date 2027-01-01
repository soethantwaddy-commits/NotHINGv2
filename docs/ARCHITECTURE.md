# NotHING MeshLink — Current Architecture

## Platform baseline

- Native Android Kotlin application using Android Views, not Jetpack Compose.
- Application ID: `com.nothing.meshlink`.
- Minimum SDK 26, compile SDK 35, Java 17, target SDK 32.
- Offline-first, Bluetooth-only scope for the current release.

## Current runtime boundaries

- **UI and navigation:** `MainActivity.kt` owns Welcome, Home/Radar, Chat, Profile, Settings, bottom navigation, permission requests, and the Bluetooth Classic connection lifecycle. The shared bottom navigation is placed as the final fixed child of each main screen.
- **Nearby discovery:** `NearbyBluetooth.kt` advertises and scans for the NotHING BLE service UUID only while Radar is active. There is no separate visibility toggle; advertising requires the optional Advertise permission.
- **Radar rendering:** `RadarView.kt` draws the idle, scanning, and connected states. It does not perform Bluetooth I/O.
- **Peer identity:** `PeerHandshake.kt` keeps Profile User ID separate from Mesh Node ID. It performs a two-step hello/profile exchange over the paired RFCOMM socket; the profile name is sent only after the remote identity hello is accepted.
- **Message protocol:** `core/mesh/MeshHelper.kt` provides a bounded message envelope, TTL validation, and a bounded duplicate cache. Multi-hop relay is intentionally disabled.
- **Security:** `core/security/MessageCrypto.kt` provides optional shared-key AES-GCM payload encryption. Local history and queued packets use Android Keystore-backed encryption in `Engine.kt`.
- **Persistence:** SQLite stores per-peer conversation history and the durable pending outbox. Outgoing message history and its queued packet are written in one database transaction. Incoming messages are persisted before delivery acknowledgement.
- **Notifications and background lifetime:** `NotificationHelper.kt` provides opt-in message and connection notifications with preview hiding, DND, and vibration preferences. `BluetoothConnectionService.kt` displays a silent foreground-service notification and keeps the process at foreground-service priority when the user enables background connection in Chat Settings.

## Message delivery path

1. The sender validates the text size and optionally encrypts the message payload with the shared key.
2. The app wraps it in a bounded packet addressed to the verified peer's Mesh Node ID.
3. The message history row and encrypted outbox packet are committed in one SQLite transaction.
4. The sender writes the packet over the verified RFCOMM socket.
5. The receiver validates the packet, decrypts if required, persists the message, then sends an acknowledgement.
6. The sender removes the matching outbox item after the acknowledgement. Unacknowledged packets are retried while the app is active and the peer is connected.
7. If the connection drops, the app retries the last verified peer while foregrounded and retains the pending outbox.

## Intentional exclusions in this release

- Wi-Fi Direct, Internet access, mesh relaying, image/file transfer, and voice messaging are not active or requested by the current app manifest.
- No camera, microphone, contacts, photo-library, or broad file permissions are requested.
- Custom sounds are deferred until after final build and physical-device verification.

## Known architectural limitations

- Bluetooth Classic socket ownership and the reader/writer lifecycle still reside in `MainActivity.kt`. The opt-in foreground service keeps the process active but does not own the socket session or independently recover it after Activity/task recreation.
- Automatic reconnect currently operates while the app is foregrounded. Force-stop and aggressive OEM battery management can still terminate the connection.
- The optional shared key is manually configured. There is no public-key exchange or key-fingerprint verification.
- Only one active peer is supported at a time.

## Next architectural improvement

Move Bluetooth Classic listener, connect, read/write, reconnect, and socket lifetime into `BluetoothConnectionService`, exposing a small bound interface for UI state and message events. The current service is only a process-lifetime foreground wrapper. Keep Radar discovery permission-scoped and foreground-only unless the user explicitly opts into a background visibility mode.
