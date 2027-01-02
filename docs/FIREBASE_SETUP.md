# Firebase project setup for NotHING MeshLink

This repository intentionally does not contain Firebase project credentials.

## Required Firebase project configuration

1. Create a Firebase project owned by the NotHING MeshLink project owner.
2. Register the Android app using the exact application ID: `com.nothing.meshlink`.
3. Enable Phone Number authentication and configure the permitted SMS regions and abuse protections.
4. Create a Cloud Firestore database in production mode.
5. Enable Firebase Storage and configure access rules.
6. Enable Firebase Cloud Messaging.
7. Set up Cloud Functions for trusted server-side operations.
8. Download the Android `google-services.json` for the registered app and place it at `app/google-services.json`. Do not commit this file to the repository.
9. Configure production Firestore and Storage Security Rules before allowing real users.
10. Configure App Check and production monitoring before public release.

## Credentials and safety

- Never place service-account JSON files, private keys, OTP provider secrets, or TURN credentials in source control.
- Do not use permissive Firestore or Storage rules in production.
- SMS OTP delivery requires a configured Firebase project, supported region, and abuse protection.
- Voice/video calling additionally requires a signaling service and a TURN relay for reliable connections across restrictive networks. Firebase alone is not a complete media relay.
- The app must not claim that OTP, messaging, cloud sync, or calls are live until the relevant backend is configured and verified.

## Current repository state

The Android app has the Firebase SDK dependencies and Android Internet/network-state permissions staged. Firebase project initialization and live service calls are deliberately pending the owner-provided project configuration.
