# NotHING MeshLink — Current Architecture

## Platform baseline

- Native Android Kotlin application using Android Views, not Jetpack Compose.
- Application ID: `com.nothing.meshlink`.
- Minimum SDK 26, compile SDK 35, Java 17, target SDK 32.
- Offline-first, Bluetooth-only scope for the current release.

## Current runtime boundaries

- **UI and navigation:** `MainActivity.kt` owns Welcome, Home/Radar, Chat, Profile, Settings, bottom navigation, permission requests, and the Bluetooth Classic connection lifecycle. The shared bottom navigation is placed as the final fixed child of each main screen.
- **Nearby discovery:** `NearbyBluetooth.kt` advertises and scans for the NotHING BLE service UUID only while Radar is active.
- **Radar rendering:** `RadarView.kt` draws the idle, scanning, and connected states. It does not perform Bluetooth I/O.
- **Peer identity:** `PeerHandshake.kt` keeps Profile User ID separate from Mesh Node ID. It performs a two-step hello/profile exchange over the paired RFCOMM socket; the profile name is sent only after the remote identity hello is accepted.
- **Message protocol:** `core/mesh/MeshHelper.kt` provides a bounded message envelope, TTL validation, and a bounded duplicate cache. Multi-hop relay is intentionally disabled.
- **Security:** `core/security/MessageCrypto.kt` provides optional shared-key AES-GCM payload encryption. Local history and queued packets use Android Keystore-backed encryption in `Engine.kt`.
- **Persistence:** SQLite stores per-peer conversation history and the durable pending outbox. Outgoing message history and its queued packet are written in one database transaction. Incoming messages are persisted before delivery acknowledgement.
- **Notifications:** `NotificationHelper.kt` provides opt-in message and connection notifications with preview hiding, DND, and vibration preferences.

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

- Bluetooth Classic socket ownership and much of the connection lifecycle still reside in `MainActivity.kt`; this should move into a dedicated foreground connection service before promising durable background connectivity.
- Automatic reconnect currently operates while the app is foregrounded. Android can suspend or terminate a background activity.
- The optional shared key is manually configured. There is no public-key exchange or key-fingerprint verification.
- Only one active peer is supported at a time.

## Next architectural improvement

Extract Bluetooth Classic listener, connect, read/write, reconnect, and socket lifetime into a foreground `BluetoothConnectionService` with a small bound interface for UI state and message events. Keep Radar discovery permission-scoped and foreground-only unless the user explicitly opts into a background visibility mode.
