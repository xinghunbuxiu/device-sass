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

Modules are introduced only when they have a concrete responsibility and testable behavior. This list is a boundary plan, not a requirement to create empty modules up front.

## Development rules

- Kotlin-first; avoid legacy DSLs and unnecessary compatibility layers.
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

## Accessibility setup

The app reports whether its own Accessibility service is enabled. To enable it:

1. Launch Lixh Device.
2. Select **Open Accessibility Settings**.
3. Find and enable the Lixh Device service in Android system settings.
4. Return to the app; the status is refreshed when the activity resumes.

Opening system settings is always an explicit user action. The app does not request this access automatically. The initial service configuration listens only for window-state-change events; it does not retrieve window content or perform gestures. This is a capability-status integration, not an automation feature.

## Shizuku capability and authorization

The `shizuku` module is an optional adapter using Shizuku API 13.1.5. Capability inspection is read-only and reports:

- Binder unavailable: user action is required to install/start Shizuku or Sui.
- Server API older than v11: the capability is unavailable.
- Binder available and this app authorized: the capability is ready.

The app's **Grant Shizuku Access** button is the only entry point that requests Shizuku authorization. The request controller first verifies Binder availability, API compatibility, and current authorization. The result listener is registered for the Activity lifetime; Binder received/dead listeners are registered while the Activity is started and removed when it stops. Returning from the Shizuku authorization UI refreshes the displayed capability state.

A denial does not trigger an automatic retry. The user may explicitly press the button again if appropriate. The app does not start Shizuku/Sui on the user's behalf.

The current integration does not execute shell commands or bind a privileged UserService. Shizuku started with ADB has fewer privileges than a root-backed service; every future privileged operation must validate the exact required permission and parameters immediately before execution.

Official developer guide: https://github.com/RikkaApps/Shizuku-API

## First acceptance milestone

Install and launch the app, read basic device metadata, report Accessibility and Shizuku availability without requesting either permission automatically, and expose a structured capability snapshot. UI automation is added only after the permission and result-verification boundaries are tested.
