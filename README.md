# NotHING — MeshLink starter

Android/Kotlin starter for offline nearby communication.

## Included in this clean replacement
- Light Android UI.
- Bluetooth Classic RFCOMM connection to already-paired phones.
- Basic text chat.
- File transfer (up to 100 MB per file).
- Voice-note recording and transfer as an audio file.
- GitHub Actions workflow that builds a debug APK.

## Not yet implemented
- Wi-Fi Direct / hotspot transport and automatic Bluetooth↔Wi-Fi switching.
- True multi-hop mesh routing / store-and-forward relay.
- Live voice calls. Voice notes are recorded then sent as files.
- Device discovery beyond the Android paired-device list.

These are intentionally not described as finished features. This starter is a Bluetooth baseline, not yet a full mesh messenger.

## Build
- Android Studio: open this folder, allow Gradle sync, then Build > Build APK(s).
- GitHub: push to `main` or `master`, or run the `Android APK` workflow manually. Download the `NotHING-debug-apk` artifact.
- JDK 17, Android SDK Platform 35, Build Tools 35.0.0, Gradle 8.9.

## Connect two phones
1. Install the APK on both Android phones.
2. Pair the phones in Android Settings → Bluetooth.
3. On phone A tap **Listen**.
4. On phone B tap **Find devices**, then tap phone A.
5. Use chat, Send file, or Voice note.

Both phones must have Bluetooth enabled and grant the requested permissions. Keep the app open while connected.

## Build error fix
The workflow deliberately does not request the obsolete SDK package named `tools`. It installs `platform-tools`, `platforms;android-35`, and `build-tools;35.0.0` instead.
