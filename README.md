# Lixh Device

Android device-side agent for the Lixh platform.

## Product direction

Lixh Device is the on-device execution agent. The primary operator interface is a PWA; a dedicated desktop controller is not a product requirement.

The main workflow is:

1. Author and validate automation scripts in the PWA.
2. Dispatch a bounded task to a paired device through the task channel.
3. Execute the task locally in the Android Agent.
4. Capture screen images and relevant device state.
5. Run OCR / visual interpretation and use the result to select the next declared action.
6. Verify the outcome and stream structured status, logs, and selected images back to the PWA.

The PWA is an editor and control surface, not an execution host. A browser cannot directly run host ADB commands or access arbitrary device files. Devices should establish an authenticated outbound connection to the task service for normal operation.

## Architecture boundaries

- app: Android application composition, onboarding, and user-facing status.
- device-core: device metadata and platform abstractions.
- capability: capability contracts and registry.
- accessibility: user-enabled screenshot capture and constrained point-tap gesture adapter; no window-tree scraping or arbitrary gestures.
- shizuku: optional Shizuku capability adapter; never a core runtime dependency.
- task-runtime: versioned script/action contracts, strict JSON codec, local session lifecycle, interpreter, cancellation, retries, and step events.
- vision: screenshot frame ownership, capture-time display geometry, and metadata.
- ocr: on-device text recognition providers, frame-relative text observations, and screenshot-to-display coordinate mapping.
- automation: Android task-action adapter that owns a per-task frame, performs bounded capture/OCR/tap operations, and rejects ambiguous text matches.
- device-transport: typed protocol-v1 message envelope, strict JSON codec, explicit local device identity backed by Android Keystore, bounded enrollment-challenge proof generation, task-offer validation, SQLite-backed durable task inbox and transactional lifecycle event outbox, plus TaskSessionCoordinator for expiry-aware acceptance, single-start execution, cancellation, terminal persistence, and interrupted-task recovery. Server enrollment, authenticated connection, and network event delivery remain planned.
- pwa/ (planned, separate application): script authoring, device inventory, task dispatch, live execution view, and artifact review.
- execution-log (planned): structured, privacy-aware execution records.
- app-adapter (planned): target-app identification and app-specific selectors/workflows.

Modules are introduced only when they have concrete responsibilities and testable behavior. This list is a boundary plan, not a requirement to create empty modules up front.

## Remote task transport

The v1 device/service contract is defined in [the task transport protocol](docs/task-transport-protocol.md). It specifies enrollment, device identity, outbound authenticated connection, durable task acceptance, idempotent delivery, ordered event replay, cancellation, and opt-in screenshot artifacts. The protocol is a design contract; no remote transport implementation is claimed yet.

## Script and execution model

Automation scripts are declarative task plans, not unrestricted Python or shell programs. A script is validated before dispatch and contains only registered action types, typed parameters, bounded retries, explicit waits, observation conditions, and success/failure criteria.

The Android Agent interprets the validated plan locally. Every action is checked again on-device immediately before execution. Each task has:
- a unique task and step identity;
- an explicit lifecycle state;
- a deadline, per-step timeout, and cancellation path;
- bounded retry and resource limits;
- structured observations and results;
- optional screenshot artifacts associated with a step.

No remote caller or script receives arbitrary shell execution. ADB commands remain a development/bootstrap mechanism and are not the general-purpose automation API.

## Image, OCR, and closed-loop automation

The intended interaction loop is:

**observe -> recognize -> decide from declared steps -> act -> observe -> verify**

- Screen capture must use an Android-supported, user-approved capture path (initially use the user-enabled Accessibility screenshot API on Android 11+; MediaProjection remains a separate option for cases that need it).
- OCR converts image regions into text observations with confidence, language codes, and pixel bounding boxes in the source-frame coordinate space. The initial ML Kit Latin and Chinese models are bundled for on-device recognition; this provider does not upload screenshots or OCR text.
- OCR bounds use pixels in the returned screenshot bitmap. Capture metadata records the display's physical pixel dimensions and rotation at capture time. The mapper scales screenshot pixel centers into the current display pixel coordinate space; the screenshot is already oriented as displayed, so rotation must not be applied a second time.
- The current adapter uses exact normalized OCR text matches; taps require exactly one match above the configured confidence threshold. Accessibility semantics are not yet implemented.
- ASSERT_TEXT always captures a fresh frame before OCR. A tap being dispatched is not proof that the intended UI state changed; follow it with ASSERT_TEXT.
- Images and OCR text can contain private information. Capture, retention, upload, redaction, and user visibility must be explicit policies.

The initial OCR engine is bundled Google ML Kit (Latin and Chinese). Accuracy and latency still require measurement on a representative real-device/app corpus; recognition remains on-device.

## Device connection and ADB

ADB wireless pairing/connect is useful for development, installation, debugging, and device recovery. It is not the normal PWA-to-device task channel.

For normal operation, the Android Agent should initiate an authenticated outbound connection to the task service and receive only tasks addressed to its paired device identity. This avoids requiring a browser PWA to execute ADB and avoids exposing ADB TCP ports to the public Internet.

Private VPN or an authenticated tunnel may be used for development and controlled remote access. Raw ADB TCP ports must never be exposed directly to the public Internet. The historical GameWxQRlogin ADB/scrcpy prototype is a technical reference for pairing, connection, device selection, and screen streaming; its desktop UI is not a required Lixh component. Do not treat its prototype as a completed or device-verified runtime.

## Security and permission boundaries

- Device pairing and task dispatch require authenticated device identity and explicit owner approval.
- Task payloads are schema-validated and bound to an allowed action registry.
- Permission and capability checks happen on-device immediately before privileged operations.
- Accessibility, MediaProjection, Shizuku, and any future Root integration require distinct capability and authorization checks.
- No silent permission prompts, background installation, or automatic activation of third-party services.
- Task results and images are scoped to the requesting account/device and use bounded retention.
- Shizuku is optional; ADB-started Shizuku does not imply root privileges.
- No arbitrary shell execution is exposed to scripts, remote callers, or general task payloads.

## Current implementation status

Implemented:
- Read-only device metadata.
- Capability contracts and deterministic capability registry.
- Vision frame metadata and user-triggered Accessibility screenshot capture on Android 11+.
- OCR result contracts with immutable observations, validated confidence/language values, and source-frame pixel bounding boxes.
- Bundled ML Kit Latin and Chinese OCR providers; the app exposes a Chinese OCR action for the latest captured frame.
- Accessibility service registration and read-only enabled-state inspection.
- Shizuku optional capability inspection and explicit permission request flow.
- Android task-action adapter for WAIT, CAPTURE_SCREEN, FIND_TEXT, TAP_TEXT, and fresh-frame ASSERT_TEXT; per-task screenshot ownership and bounded asynchronous waits.
- Local TaskSession with single-use execution, cooperative cancellation, terminal result mapping, and deterministic adapter cleanup.
- App-level local capture task entry point with step-event feedback and cancellation.
- Explicit local pending device identity creation: random opaque device ID, P-256 signing key through Android Keystore, public-key export, bounded challenge signing, fail-closed key-loss handling, and explicit local reset. A strict challenge/proof JSON codec rejects unknown fields and oversized payloads. A proof factory validates server challenge device binding, nonce, expiry, organization, and signs a domain-separated payload; its API requires an explicit local user-confirmation flag before signing. Unit tests verify identity lifecycle and proof validation with test key providers; real Android Keystore behavior still requires physical-device validation.
- CI build, module unit tests, and debug APK artifact upload. Android CI run #192 (commit `4ef4778`) passed, including device identity, explicit enrollment confirmation, strict challenge-codec, SQLite inbox/outbox, coordinator lifecycle tests, and debug APK upload. The device-transport module tests SQLite inbox/outbox persistence, atomic state-plus-event rollback, monotonic acknowledgement cursors, expiry boundaries, duplicate suppression, and TaskSessionCoordinator lifecycle behavior.

Not implemented yet:
- PWA script editor and live remote task transport; only the protocol envelope/codec exists in device-transport.
- Server-side device enrollment, credential issuance/rotation/revocation, authenticated connection, live task delivery, server-driven outbox acknowledgement, heartbeat, and result streaming. The local identity is pending only; creating it does not enroll the device or authorize remote task execution. The local outbox persists ordered events and exposes an acknowledgement cursor, but no network sender/receiver consumes it yet. TaskSessionCoordinator currently connects validated JSON offers to the durable inbox and local TaskSession, but is not wired into Android App startup or a remote channel.
- Streamed screenshot artifact handling and remote result delivery.
- Mapping validation on physical devices with different display sizes, densities, and rotations.
- OCR accuracy and latency validation on a representative real-device/app corpus.
- Full closed-loop task verification against real target applications.
- Physical-device validation of the app-level local task session, Accessibility screenshot capture, cancellation, and resource cleanup.
- PWA control surface and backend task routing.

CI success verifies compilation and unit tests only. It does not replace real-device validation of Android permissions, screen capture, OCR accuracy, or UI automation.

## Physical-device acceptance

Use [the physical-device acceptance checklist](docs/device-acceptance.md) to validate installation, capability discovery, user-triggered screenshots, on-device OCR, local task execution, cancellation, and lifecycle behavior. These checks are separate from CI and must be recorded against an actual device.

## Development rules

- Kotlin-first for the Android Agent.
- Keep PWA and service implementation separate from Android platform code.
- No arbitrary shell execution exposed to scripts, remote callers, or general task payloads.
- Permission checks happen on-device immediately before privileged operations.
- Every task has explicit state, bounded execution time, cancellation, and observable result.
- Add tests with each behavior; do not claim validation that has not been run.
- Keep commits small and reviewable.

## Capability contract

The capability module is platform-neutral at its public boundary:

- A CapabilityProvider performs a read-only local inspection.
- Inspection must not open permission dialogs, start services, or execute privileged work.
- A CapabilityDescriptor reports a stable ID, state, provider identity, optional provider version, and a non-sensitive reason code.
- A CapabilityRegistry produces a deterministic snapshot and isolates provider inspection exceptions as ERROR.
- Duplicate capability IDs are rejected; one provider owns one capability ID in a snapshot.

AVAILABLE means the provider reports its prerequisite state as ready. It is not a blanket authorization to execute arbitrary operations. Every privileged operation must still re-check its own permission and parameters at execution time.

## Accessibility setup

The app reports whether its own Accessibility service is enabled. To enable it:

1. Launch Lixh Device.
2. Select **Open Accessibility Settings**.
3. Find and enable the Lixh Device service in Android system settings.
4. Return to the app; the status is refreshed when the activity resumes.

Opening system settings is always an explicit user action. The service listens only for window-state-change events, does not retrieve window content, and declares gesture capability only for the constrained point-tap adapter. It remains user-enabled in Android settings.

## Shizuku capability and optional setup

The shizuku module is an optional adapter using Shizuku API 13.1.5. Lixh Device does not bundle or silently install the Shizuku service.

When the user selects **Enable Shizuku**, Lixh Device checks Binder/API/authorization state and guides the user to install or start Shizuku when needed. Installation, service startup, and permission approval remain explicit user actions. The current integration does not execute shell commands or bind a privileged UserService.

Shizuku is not required for the PWA/task/vision architecture. Any future privileged operation must validate its exact required permission and parameters immediately before execution. A Shizuku service started through ADB has fewer privileges than a root-backed service.

Official developer guide: https://github.com/RikkaApps/Shizuku-API
