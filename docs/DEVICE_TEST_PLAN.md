# NotHING MeshLink — Final Device Verification Plan

This checklist is intended for the final build only. Do not ask the user to install or test intermediate builds. CI tests and APK compilation cannot validate Bluetooth radios, Android pairing dialogs, background behavior, or battery use.

## Required setup

- Two physical Android phones with Bluetooth LE and Bluetooth Classic.
- Install the same final APK on both phones.
- If possible, test one phone on Android 8–11 and another on Android 12 or newer.
- For notification permission testing, use Android 13 or newer.

## UI, layout, and navigation

- [ ] Welcome shows the approved monochrome N-in-circle logo.
- [ ] Home shows the large Radar instead of center menu grids.
- [ ] Radar is idle and still until tapped.
- [ ] Tapping Radar starts the scan animation; tapping again stops it.
- [ ] A connected Radar remains still and shows the local user and connected peer name.
- [ ] Tapping Radar while connected opens a disconnect confirmation, not a new scan.
- [ ] Cancel keeps the connection; confirming disconnect returns Radar to its original idle state.
- [ ] A manual disconnect does not automatically reconnect until the user starts Radar again.
- [ ] Home / Chats / Profile / Settings navigation stays fixed at the same bottom position.
- [ ] Settings and Chat navigation do not float, shift, or disappear.
- [ ] Screen padding and shared layout spacing remain consistent.
- [ ] Switching Dark / Light / System themes updates every main screen.
- [ ] Switching Myanmar / English (UK) updates the main navigation, Radar, Chat, Profile, and Settings labels.

## Permission and privacy checks

- [ ] On Android 12+, Radar requests Scan and Connect plus optional Advertise. If Advertise is denied, scanning still works but this phone is not discoverable.
- [ ] If Advertise is denied, Radar can still scan and clearly explains that this phone is not discoverable.
- [ ] On Android 11 and earlier, location permission is requested only for Bluetooth discovery.
- [ ] Notifications permission is requested only after the user enables notifications.
- [ ] No camera, microphone, contacts, photo-library, broad file access, Wi-Fi, or Internet permission is requested.
- [ ] Denying optional permissions does not crash the app.
- [ ] Leaving Home or pausing the app stops BLE scan and advertising.
- [ ] BLE discovery does not reveal the Android hardware name or profile name before the NotHING handshake.

## Bluetooth discovery, pairing, and identity

- [ ] Start Radar on both phones and confirm each can discover the other.
- [ ] Disable Nearby Visibility on one phone; confirm it can scan but is not advertised to the other.
- [ ] Tap Connect and confirm Android pairing begins when the phones are not already bonded.
- [ ] Confirm the app connects automatically after pairing succeeds, without requiring a second Connect tap.
- [ ] Confirm non-NotHING devices or malformed app handshakes are rejected.
- [ ] Confirm the profile display name appears only after the two-step NotHING identity/profile handshake.
- [ ] Confirm the User ID and Mesh Node ID are distinct and stable across app restarts.
- [ ] Confirm only one active peer is accepted.

## Text messaging and storage

- [ ] Send text from phone A to phone B and from B to A.
- [ ] Confirm the receiving message is saved before the sender receives its delivery acknowledgement.
- [ ] Confirm duplicate packets do not create duplicate message bubbles.
- [ ] Restart the receiving app and replay the same packet ID; confirm it is acknowledged again without creating a duplicate message.
- [ ] Send a message while disconnected after a previous peer has been verified; confirm it is saved and queued for that peer.
- [ ] Reconnect to that same peer; confirm the queued message is delivered.
- [ ] Disconnect during a send; confirm the outbox retries after reconnect.
- [ ] Close and reopen the app; confirm chat history remains.
- [ ] Connect to a second peer; confirm each peer has a separate conversation history.
- [ ] Reconnect to the first peer; confirm its previous conversation returns.
- [ ] Confirm messages larger than the 8 KB UTF-8 limit are rejected clearly.
- [ ] Confirm local message history and pending packets remain encrypted at rest.

## Shared-key security

- [ ] Set the same strong shared key on both phones and confirm the identity/profile handshake succeeds.
- [ ] Confirm text messages are readable on both phones when keys match.
- [ ] Change or remove the key on one phone; confirm the handshake/message is rejected.
- [ ] Confirm encryption failure never silently falls back to plaintext.
- [ ] Confirm the profile name is not sent before the app identity hello is accepted.

## Notifications

- [ ] Enable notifications and grant Android notification permission when prompted.
- [ ] Receive a message while the app is in the background; confirm a notification appears.
- [ ] Tap the notification; confirm the Chat screen opens.
- [ ] Disable message preview or enable Hide message content; confirm the message text is hidden.
- [ ] Enable Do Not Disturb; confirm message and connection notifications are suppressed.
- [ ] Toggle vibration and confirm the new notification channel behavior.
- [ ] Confirm no custom sound plays before the approved sound pack is integrated.

## Background and battery

- [ ] Enable **Keep Bluetooth active in background** in Chat Settings.
- [ ] Keep a verified Bluetooth connection active while switching to another app.
- [ ] Confirm the silent NotHING Bluetooth foreground-service notification appears.
- [ ] Disable the setting and confirm the service notification disappears.
- [ ] Tap the service notification and confirm Chat opens.
- [ ] Receive a message while the app is backgrounded and confirm the message notification appears when enabled.
- [ ] Turn the screen off for an extended period and record whether the connection remains active.
- [ ] Remove the app task and confirm the service and connection stop cleanly.
- [ ] Force-stop or reclaim the app and confirm the documented reconnect behavior.
- [ ] Record battery use during a 30-minute connected session.

**Verification status:** Not yet run on physical devices. The automated test and final APK workflow must pass before requesting this checklist from the user.
