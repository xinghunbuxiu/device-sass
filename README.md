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

## First acceptance milestone

Install and launch the app, read basic device metadata, report Accessibility and Shizuku availability without requesting either permission automatically, and expose a structured capability snapshot. UI automation is added only after the permission and result-verification boundaries are tested.