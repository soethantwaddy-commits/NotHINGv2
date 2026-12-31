# Professional Rebuild Plan

## Stage 1 — Foundation
- Create a dedicated rebuild branch.
- Establish package boundaries and shared design tokens.
- Document architecture, build rules and migration order.
- Exclude raster artwork from the new foundation.

## Stage 2 — Application shell
- Extract application setup, lifecycle and navigation from the current activity.
- Introduce screen-level View controllers while retaining native Android Views.
- Centralize permissions and back navigation.

## Stage 3 — Communication core
- Separate Bluetooth RFCOMM, Wi-Fi Direct and socket transport implementations.
- Add transport-neutral peer and connection contracts.
- Keep mesh packet handling independent from the UI.

## Stage 4 — Data and security
- Separate encrypted storage, message history, receipts and outbox.
- Isolate shared-key encryption and document limitations.
- Add unit tests for packet validation and persistence.

## Stage 5 — Screens
- Rebuild Welcome, Policies, 4x2 Main Menu, Dashboard, Chat, Radar, Contacts,
  Wi-Fi Direct, Mesh, Settings and About as separate screen packages.
- Keep approved flows and content; use neutral placeholders until artwork is approved.

## Stage 6 — Verification
- Run GitHub Actions on every rebuild commit.
- Fix compilation and test failures.
- Verify APK artifact creation.
- Complete two-/three-device tests before claiming production readiness.

## Explicitly not claimed
- No real-device validation is complete until the test plan is executed.
- Mesh flooding is not shortest-path routing.
- Background connectivity is not guaranteed without a foreground service.
