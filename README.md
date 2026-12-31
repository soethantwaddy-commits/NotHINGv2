# NotHING MeshLink

An Android-native Kotlin app for nearby offline communication. The project uses the classic Android View system (not Jetpack Compose) and keeps Bluetooth Classic and Wi-Fi Direct as local transports.

## Current implementation

- Premium dark interface with Electric Mint Teal accents, immersive Welcome screen, and adaptive launcher icon.
- Bluetooth Classic RFCOMM messaging with multiple connected peers per listening device.
- Wi-Fi Direct discovery, peer connection, and multi-client Wi-Fi socket hosting.
- TTL-limited mesh packet flooding across connected Bluetooth and Wi-Fi links, with duplicate-message protection.
- Text and image messages, local message history, reply/forward/copy actions, and message search.
- Delivery acknowledgements, read receipts, and a persistent encrypted outbox for pending text/image messages.
- Optional shared-key AES-GCM encryption for text and image messages. Every participating device must be configured with the same passphrase.
- Android Keystore AES-GCM encryption for local chat history, pending messages, and saved shared-key material.
- Chunked file transfer for files up to 100 MB, plus voice-note recording and transfer.
- GitHub Actions builds a debug APK on pushes to repository branches.

## Known limitations

- Mesh routing is TTL-limited flooding, not shortest-path routing or a fully autonomous ad-hoc mesh. Devices still need to establish Bluetooth or Wi-Fi Direct links.
- Automatic Bluetooth/Wi-Fi transport switching, a persistent foreground connection service, and automatic background reconnection are not implemented. Android may suspend or terminate connections when the app is backgrounded; keep the app open during active transfers.
- Shared-key encryption currently protects text and image messages. File and voice-note transfers are not encrypted by that shared key.
- Shared-key setup is manual; there is no automatic public-key exchange, device verification, or key fingerprint confirmation.
- File transfer currently has no resume/retry protocol for missing chunks.
- Live voice calls are not implemented. Voice notes are recorded and sent as files.
- Real-device testing across two or more Android phones is still required, especially for Wi-Fi Direct group behavior, multi-hop relaying, and large transfers.

These limitations are stated explicitly so the app does not imply that untested capabilities are complete. See [the real-device verification checklist](docs/DEVICE_TEST_PLAN.md) before treating the mesh features as field-tested.

## Build

- Android application module: `app`
- Package: `com.nothing.meshlink`
- Native Kotlin Views; no Compose migration.
- JDK 17, compile SDK 35, min SDK 26, target SDK 32.
- GitHub Actions workflow: `.github/workflows/android.yml`
- Workflow artifact: `NotHING-APK`

Every branch push runs `gradle assembleDebug` and uploads the debug APK artifact. Open the repository's **Actions** tab, select the latest **Build NotHING APK** run, and download the `NotHING-APK` artifact when the run succeeds.

## Connect two phones

### Bluetooth

1. Enable Bluetooth on both phones and pair them in Android Settings.
2. On the first phone, open Chat and tap **Listen BT**.
3. On the second phone, tap **Paired BT** and select the first phone.
4. Keep the app open while using the connection.

### Wi-Fi Direct

1. Open **Wi-Fi Direct** on both phones and grant the requested nearby/location permission.
2. On the first phone, tap **Discover nearby devices**, then select the second phone.
3. After the Wi-Fi Direct group is connected, tap **Host Wi-Fi chat** on the group owner.
4. On the other phone, tap **Join Wi-Fi chat**.

The phone acting as the Wi-Fi Direct group owner must host the socket before the other phone joins it.

### Messages and security

- Text and image messages are saved locally and queued when no transport is connected. They are retried when a peer reconnects.
- To enable shared-key encryption, open **Settings → Privacy & Security** and set the same strong passphrase on every participating device before sending messages.
- If a device does not have the same passphrase, it cannot decrypt encrypted text/image messages.
- Voice notes require microphone permission. File and voice-note transfers are not protected by the optional shared-key encryption yet.
- Received files are saved in the app-specific Downloads folder under `NotHING_Received`.

## Project structure

- `MainActivity.kt`: native View screens and user interaction.
- `Engine.kt`: theme helpers, local encrypted storage, message protocol, Bluetooth/Wi-Fi support, mesh relay, and file transfer.
- `app/src/main/AndroidManifest.xml`: application and platform permissions.
- `.github/workflows/android.yml`: CI debug APK build.
