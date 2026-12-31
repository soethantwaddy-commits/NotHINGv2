# NotHING MeshLink

NotHING MeshLink is a native Android Kotlin app for nearby, offline communication.

## Current project state

- Android Views UI (not Jetpack Compose).
- Package / application ID: `com.nothing.meshlink`.
- Bluetooth Classic RFCOMM chat with paired devices.
- Text and compressed image messages.
- Local chat history.
- Wi-Fi Direct peer discovery and a manual TCP host/client socket.
- BLE and paired-device radar scan.
- Basic TTL-based packet relay across whichever Bluetooth and Wi-Fi socket links are active.

## Mesh relay limitations

The app has an early relay layer with duplicate-packet suppression and a hop limit. It is not yet a production mesh network. The Wi-Fi Direct socket helper currently accepts one TCP peer at a time. Store-and-forward, automatic route discovery, multi-peer connection management, encryption, and reliable delivery acknowledgements are not implemented. These capabilities require further engineering and multi-device testing before they can be described as complete.

## Build

GitHub Actions builds a debug APK using JDK 17 and Gradle 8.9.

- Minimum SDK: 26
- Target SDK: 32
- Compile SDK: 35
- Java / Kotlin JVM target: 17

Push to `main` or a `codex/**` branch, or run the workflow manually. Download the `NotHING-APK` artifact from the completed workflow run.

## Test plan

1. Install the debug APK on two Android phones.
2. Pair the phones in Android Settings → Bluetooth.
3. On phone A, open Chat and tap **Listen BT**.
4. On phone B, open Chat → **Paired BT** and connect to phone A.
5. Send text and an image in both directions.
6. Separately test Wi-Fi Direct: discover peers, connect, then start the host socket on one device and the client socket on the other.
7. For relay testing, use at least three devices with more than one active link and verify that a message is displayed once and does not circulate indefinitely.

A successful code build does not by itself verify radio connectivity or multi-hop behavior on physical devices.
