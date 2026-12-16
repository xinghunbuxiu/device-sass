# Lixh Device

Android device-side agent for the Lixh platform.

## Project status

This repository is the clean implementation of Lixh Device. The historical `ActivtyChange` repository is a reference only; its implementation is not imported wholesale.

## Initial engineering scope

1. Device identity and read-only device information.
2. Capability discovery and availability reporting.
3. Explicit permission and privilege-state inspection.
4. Local task execution with bounded inputs, cancellation, timeouts, and verifiable results.
5. Structured execution logs.

Accessibility and Shizuku are optional capability providers. Shizuku is not a runtime prerequisite. No cloud endpoint may submit arbitrary shell commands to the device.

## Architecture boundaries

- `app`: Android application composition and user-facing status.
- `device-core`: device metadata and platform abstractions.
- `capability`: capability contracts and registry.
- `accessibility`: Accessibility capability adapter.
- `shizuku`: optional Shizuku capability adapter.
- `task-runtime`: bounded task lifecycle and execution contracts.
- `execution-log`: structured local execution records.
- `app-adapter`: target-app identification and app-specific adapters.
- `vision`: reserved for a later, separately validated implementation.
- `desktop/` (planned): separate desktop controller for host-side ADB and scrcpy. It is not part of the Android application or its Gradle modules.

Modules are introduced only when they have a concrete responsibility and testable behavior. This list is a boundary plan, not a requirement to create empty modules up front.

## Development rules

- Kotlin-first for the Android Agent; keep desktop technology isolated in `desktop/`.
- No arbitrary shell execution exposed to scripts, remote callers, or general task payloads.
- Permission checks happen on-device immediately before privileged operations.
- Every task has an explicit state, bounded execution time, and observable result.
- Add tests with each behavior; do not claim validation that has not been run.
- Keep commits small and reviewable.

## Capability contract

The `capability` module is platform-neutral at its public boundary:

- A `CapabilityProvider` performs a read-only local inspection.
- Inspection must not open permission dialogs, start services, or execute privileged work.
- A `CapabilityDescriptor` reports a stable ID, state, provider identity, optional provider version, and a non-sensitive reason code.
- A `CapabilityRegistry` produces a deterministic snapshot and isolates provider inspection exceptions as `ERROR`.
- Duplicate capability IDs are rejected; one provider owns one capability ID in a snapshot.

`AVAILABLE` means the provider reports its prerequisite state as ready. It is not a blanket authorization to execute arbitrary operations. Every privileged operation must still re-check its own permission and parameters at execution time.

## Desktop ADB and scrcpy direction

The desktop controller owns the host computer's ADB executable, USB/Wireless debugging connections, device inventory, and optional scrcpy processes. ADB is a desktop-to-device transport/bootstrap channel, not an Android app dependency. scrcpy is an optional desktop-side screen mirror/control process bound to an explicitly selected device serial.

Reusable host-side ADB and scrcpy primitives from the historical GameWxQRlogin prototype have been migrated into [desktop/adb-bridge](desktop/adb-bridge/) as a standalone Rust library. It covers ADB discovery, wireless pair/connect/disconnect, endpoint and serial validation, bounded process execution, and per-device scrcpy process management. The desktop UI is not yet implemented or connected to this library. See [Desktop ADB Bridge](docs/desktop-adb-bridge.md) for boundaries and migration status.

Wireless ADB pairing and connection use separate Android-displayed endpoints. Remote access may use a private VPN or authenticated tunnel, but raw ADB TCP ports must never be exposed directly to the public Internet. ADB-assisted Accessibility enablement is a separate, explicitly authorized operation and is not yet implemented.

## Accessibility setup

The app reports whether its own Accessibility service is enabled. To enable it:

1. Launch Lixh Device.
2. Select **Open Accessibility Settings**.
3. Find and enable the Lixh Device service in Android system settings.
4. Return to the app; the status is refreshed when the activity resumes.

Opening system settings is always an explicit user action. The app does not request this access automatically. The initial service configuration listens only for window-state-change events; it does not retrieve window content or perform gestures. This is a capability-status integration, not an automation feature.

## Shizuku capability and optional setup

The `shizuku` module is an optional adapter using Shizuku API 13.1.5. Lixh Device does not bundle or silently install the Shizuku service.

When the user selects **Enable Shizuku**:

1. Lixh Device checks whether the Shizuku Binder is available, whether the service API is supported, and whether this app is already authorized.
2. If the Binder is unavailable, the app opens the installed Shizuku manager when present. Otherwise, it opens the official download page: https://shizuku.rikka.app/download/
3. The user installs Shizuku if needed, then follows Shizuku's own instructions to start its service. On non-rooted devices this generally requires ADB; Android 11 and newer provide on-device Wireless debugging, while older versions generally require a computer.
4. The user returns to Lixh Device and selects **Enable Shizuku** again. Lixh Device re-checks service/API compatibility before requesting its own authorization.
5. If the service API is older than v11, the capability is reported as unavailable instead of repeatedly requesting permission.

Package visibility for the Shizuku manager is declared narrowly in the app manifest. The app does not download or install APK files itself, does not start the Shizuku service on the user's behalf, and does not automatically retry a denied permission request.

Capability inspection remains read-only:

- Binder unavailable: user action is required to install/start Shizuku.
- Server API older than v11: the capability is unavailable.
- Binder available and this app authorized: the capability is ready.

The app's permission request is made only after an explicit user action. The result listener is registered for the Activity lifetime; Binder received/dead listeners are registered while the Activity is started and removed when it stops. Returning from the Shizuku manager or authorization UI refreshes the displayed capability state.

The current integration does not execute shell commands or bind a privileged UserService. Shizuku started with ADB has fewer privileges than a root-backed service; every future privileged operation must validate the exact required permission and parameters immediately before execution.

Official developer guide: https://github.com/RikkaApps/Shizuku-API

## First acceptance milestone

Install and launch the app, read basic device metadata, report Accessibility and Shizuku availability without requesting either permission automatically, and expose a structured capability snapshot. UI automation is added only after the permission and result-verification boundaries are tested.
