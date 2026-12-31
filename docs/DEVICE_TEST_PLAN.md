# NotHING MeshLink — Device Verification Plan

This checklist is for real Android devices. GitHub Actions can compile the APK, but it cannot verify Bluetooth radios, Wi-Fi Direct group behavior, microphone hardware, or multi-hop delivery.

## Required test setup

- At least two Android phones for point-to-point tests.
- Preferably three phones for relay tests.
- Test once on Android 8–11, Android 12, and Android 13 or newer if available.
- Install the same APK build on every test phone.

## UI and permissions

- [ ] Welcome artwork fills the screen; only **Get Started** navigates.
- [ ] Status and navigation bars remain hidden during app screens.
- [ ] Home cards open all existing sections.
- [ ] Bluetooth, location/nearby, and microphone permissions are requested only when needed.
- [ ] Denying a permission does not crash the app; retry after granting it.

## Bluetooth Classic

- [ ] Pair two phones in Android Settings.
- [ ] Start **Listen BT** on phone A and connect from phone B using **Paired BT**.
- [ ] Send text in both directions.
- [ ] Connect a second peer to the listening phone and confirm both can exchange messages.
- [ ] Turn Bluetooth off/on and confirm the UI reports disconnects without crashing.

## Wi-Fi Direct

- [ ] Discover nearby Wi-Fi Direct peers.
- [ ] Connect the phones and confirm connection status updates.
- [ ] Start **Host Wi-Fi chat** on the group owner and **Join Wi-Fi chat** on the other phone.
- [ ] Send text and image messages.
- [ ] Connect more than one Wi-Fi client to the group owner and check message fan-out.

## Mesh relay and message state

- [ ] Connect A↔B and B↔C using available transports.
- [ ] Send a broadcast from A and confirm C receives it through B.
- [ ] Confirm duplicate packets do not create duplicate chat bubbles.
- [ ] Send while offline, reconnect, and confirm queued text/image messages are retried.
- [ ] Confirm delivery acknowledgement appears after a peer receives a message.
- [ ] Open the receiving chat and confirm read receipts reach the sender.

## Security and storage

- [ ] Set the same shared passphrase (12+ characters) on two phones.
- [ ] Confirm text and image messages decrypt on the phone with the same key.
- [ ] Confirm a phone with a different or missing key cannot read encrypted messages.
- [ ] Confirm chat history and pending-message data remain available after app restart.
- [ ] Confirm file and voice-note transfers are treated as unencrypted until file encryption is added.

## File transfer and voice notes

- [ ] Transfer a small document and image.
- [ ] Transfer a file larger than 10 MB.
- [ ] Transfer a file near the 100 MB limit.
- [ ] Confirm files arrive in the app-specific Downloads/NotHING_Received folder.
- [ ] Start and stop a voice note; confirm the audio file reaches the other phone.
- [ ] Deny microphone permission and confirm the app remains usable.
- [ ] Interrupt a file transfer and document the incomplete-transfer behavior; resume/retry is not implemented yet.

## Background and battery behavior

- [ ] Keep a connection active while switching briefly to another app.
- [ ] Confirm what happens when the screen turns off and when Android reclaims the app.
- [ ] Record battery use during a longer session.

**Current verification status:** GitHub Actions debug APK builds have succeeded on this branch. The device checklist above has not been run because physical multi-phone testing is not available from the CI environment.
