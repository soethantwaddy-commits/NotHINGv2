# NotHING MeshLink — Architecture

## Platform baseline
- Native Android Kotlin application using Android Views, not Jetpack Compose.
- Application ID: com.nothing.meshlink.
- Minimum SDK 26, compile SDK 35, Java 17.
- Offline-first peer-to-peer communication.

## Package boundaries
- app: application configuration and lifecycle.
- core: Bluetooth, Wi-Fi Direct, mesh, security, storage and common infrastructure.
- data: data models and repository implementations.
- domain: business models and use cases.
- ui: screens, navigation and centralized design tokens.

## Dependency direction
- UI depends on domain-facing contracts, not socket implementations.
- Domain logic does not depend on Android Views.
- Data and core implement interfaces required by domain.
- Transport-specific details stay inside their respective core packages.

## Rebuild rules
1. Keep the application ID stable for future in-place updates.
2. Preserve approved features while migrating one responsibility at a time.
3. Keep secrets and message persistence behind storage/security boundaries.
4. Do not add raster artwork to the foundation; approved artwork comes later.
5. Keep the main branch unchanged until validation and explicit approval.
