# NotHING MeshLink — Full Internet System

## Product priorities

- Internet is the primary transport whenever available.
- Nearby Bluetooth MeshLink communication remains a supported fallback.
- Ordinary Bluetooth devices and audio receivers remain Radar-only and must never appear as MeshLink Chat contacts.
- Keep the approved monochrome visual direction and persistent shared navigation.
- Home is an Internet-first dashboard; Radar remains a separate destination.

## Planned system areas

1. Phone Number + OTP account authentication.
2. Unique user-selected Custom Username with server-enforced uniqueness.
3. Profile photo, display name, username, bio, online/offline presence, and profile privacy.
4. Internet-first user discovery and Home dashboard.
5. Real-time one-to-one messaging with durable message IDs, server timestamps, delivery/read states, retries, and offline outbox.
6. Reply, forward, edit, delete, reactions, search, and pinned messages.
7. Photo, video, document, audio, and voice-message upload/download.
8. Push notifications and per-conversation notification controls.
9. End-to-end encryption with a reviewed key-management and device-verification design.
10. Voice/video calling, group calls, call history, signaling, and TURN relay.
11. Groups and communities with roles, invitations, and membership controls.
12. Cloud synchronization, backup/restore, multi-device sessions, and account deletion.
13. Hybrid transport coordination: Internet first; Bluetooth MeshLink fallback only when Internet is unavailable, with explicit message IDs and duplicate-safe synchronization.

## Implementation order

- Phase 1: Firebase project wiring, authentication, account/profile data model, and security rules.
- Phase 2: user discovery, Internet Home, and real-time one-to-one text messaging.
- Phase 3: delivery/read states, offline outbox, push notifications, and sync.
- Phase 4: media storage, group messaging, and community features.
- Phase 5: end-to-end encryption and device/session security review.
- Phase 6: voice/video calls, signaling, TURN infrastructure, and call notifications.
- Phase 7: integrate Internet-first routing with the existing Bluetooth fallback and run regression tests.

## Important release gates

- Never ship with open Firestore or Storage rules.
- Never store OTP codes or private encryption keys in plaintext.
- Verify account deletion and data-retention behavior.
- Verify duplicate suppression and message ordering during Internet/Bluetooth handover.
- Test on real devices and real networks before declaring calls or delivery guarantees complete.

## External setup dependency

The repository owner must create the Firebase project, register `com.nothing.meshlink`, enable the required Firebase products, and provide the generated `app/google-services.json` through a secure project workflow. TURN credentials and any server secrets must be configured outside source control.
