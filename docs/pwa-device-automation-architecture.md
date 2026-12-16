# Lixh Device: PWA-to-Agent Automation Architecture

## 1. Goal

Build a closed-loop Android automation system controlled from a PWA. The product value is not a desktop ADB console. The essential path is:

**script authoring -> validation -> task dispatch -> on-device execution -> image acquisition -> OCR/observation -> next action -> outcome verification -> feedback**

The PWA is the control plane. The Android Agent is the execution plane. A task service routes work and relays events; it does not turn arbitrary remote text into shell commands.

## 2. Components and ownership

### PWA
- Create/edit versioned automation scripts.
- Validate script schema and show static execution estimates/risks.
- Select paired devices and explicitly dispatch/cancel tasks.
- Show task state, current step, logs, OCR observations, and authorized image artifacts.
- Manage device pairing and per-device automation permissions.

The PWA cannot directly invoke host ADB binaries or bypass browser sandbox restrictions. It communicates with the task service over authenticated HTTPS/WebSocket.

### Task service
- Authenticate users and device identities.
- Maintain device presence and pairing/ownership.
- Queue and route tasks to the intended device.
- Deliver versioned, schema-validated task payloads.
- Relay task state, step events, bounded logs, and image artifact references.
- Enforce account/device scope, quotas, expiry, and retention.

It is a relay and policy enforcement point, not a remote shell.

### Android Agent
- Establish an authenticated outbound connection.
- Verify task signature/identity, schema version, target device, expiry, and allowed actions.
- Execute registered actions locally.
- Acquire observations and screenshots only under the relevant Android permission.
- Run OCR locally initially where practical; return structured observations.
- Verify expected state transitions and report results.
- Support cancellation, process death recovery, and bounded resource use.

### ADB and scrcpy
- ADB: installation, debugging, log collection, wireless pairing, and controlled recovery.
- scrcpy: optional engineering/reference tool for desktop screen inspection.
- Neither is required for normal PWA task dispatch once the Agent is installed and paired.
- Never expose ADB TCP ports directly to the public Internet.

## 3. Task script format

Scripts must be declarative and versioned. They are not arbitrary Python, JavaScript, Kotlin, or shell code.

A script contains:
- schemaVersion
- scriptId and version
- target app/package constraints (optional)
- ordered steps with stable step IDs
- typed action names from a registered allowlist
- typed arguments with strict size/range validation
- bounded wait/retry policies
- observation predicates
- success, failure, and cancellation conditions

Initial action vocabulary should remain small:
- wait: bounded delay or wait for a condition.
- capture_screen: request a user-authorized screenshot.
- find_text: query OCR observations for text/region/confidence.
- tap: tap a validated coordinate or semantic Accessibility target.
- swipe: bounded gesture with validated coordinates/duration.
- input_text: only through an explicitly supported, user-authorized input path.
- assert_state: verify a recognized UI/device condition.
- finish: return a structured terminal result.

Do not add loops, dynamic code evaluation, arbitrary selectors, or unrestricted filesystem/network operations to the first version. If repetition is needed, use explicit bounded retry fields on a step.

## 4. Runtime lifecycle

Suggested task states:

**CREATED -> VALIDATED -> QUEUED -> DELIVERED -> ACCEPTED -> RUNNING -> SUCCEEDED | FAILED | CANCELLED | EXPIRED**

Delivery and execution are separate:
- A transport acknowledgement means the Agent received the task.
- An acceptance means the Agent validated it and can start.
- A step result means that step completed.
- A task success means its declared final condition was verified.

Each task has a deadline. Each step has a timeout. Cancellation is cooperative and checked between actions and waits. The Agent must not report success merely because an input event was sent.

## 5. Observation and image pipeline

### Capture
Evaluate Android MediaProjection first because it provides screen frames without requiring ADB to remain connected. The user must explicitly approve capture through Android's system flow. Respect foreground-service and lifecycle requirements for the target Android version. Do not attempt hidden capture.

### OCR
An OCR observation should include:
- source frame ID and capture timestamp;
- recognized text;
- confidence;
- bounding box in source-image coordinates;
- image width/height and rotation;
- optional language/script metadata.

Keep the raw image and OCR output linked by frame ID. OCR text alone is not a stable UI identity.

### Coordinate normalization
Before tapping an OCR box, map image coordinates to the active display coordinate space. Account for rotation, density, status/navigation bars, display cutouts, crop, and scaling. Reject out-of-bounds or stale coordinates.

### Closed-loop policy
For each action:
1. Acquire a fresh observation.
2. Match a declared predicate (text, region, confidence, semantic node, or app state).
3. Choose only the next action already declared in the script.
4. Validate permissions and parameters locally.
5. Execute the action.
6. Acquire a new observation.
7. Verify the expected state transition.
8. Continue, retry within the declared bound, or fail with evidence.

Prefer Accessibility node semantics where available and stable. Use OCR/coordinates when semantic access is unavailable. A gesture being dispatched is not proof of task success.

## 6. Security and privacy

- Pairing is explicit and binds a device to an account/owner.
- Device connections are outbound and authenticated; use TLS and short-lived task credentials.
- Tasks are scoped to a device and expire.
- The Agent enforces an action allowlist regardless of PWA-side validation.
- No arbitrary shell, code evaluation, or unrestricted remote file access.
- Permission checks occur immediately before each protected operation.
- MediaProjection consent is user-controlled and revocable.
- Image/OCR data may contain credentials, messages, and personal information. Define capture indicators, upload controls, redaction, retention, deletion, and access audit before cloud image storage.
- Logs must avoid secrets and minimize captured text.

## 7. Implementation sequence

### Phase A — Contracts first
1. Define task/script schema and versioning.
2. Define action registry and typed argument validation.
3. Define task state machine, cancellation, timeout, and result contracts.
4. Add pure Kotlin tests; no network or Android permission dependencies.

### Phase B — Local execution
1. Implement local task interpreter with fake action providers.
2. Add bounded wait, capture request, observation predicate, and assertion.
3. Add structured execution events and deterministic tests.

### Phase C — Device observations
1. Implement explicit MediaProjection consent and capture lifecycle.
2. Add frame metadata and coordinate transforms.
3. Add OCR provider behind an interface.
4. Test confidence thresholds, coordinate mapping, rotation, and stale-frame rejection.

### Phase D — UI actions
1. Implement Accessibility node inspection with the minimum required event/content flags.
2. Add tap/swipe/input providers with explicit permission checks.
3. Verify each action against a subsequent observation.
4. Add cancellation and failure recovery.

### Phase E — PWA and task delivery
1. Define device identity/pairing protocol.
2. Implement authenticated outbound device connection.
3. Add task routing, acknowledgements, event streaming, and artifact references.
4. Build PWA script editor, device selector, dispatch, and live execution view.

Do not start with a full PWA UI or cloud image pipeline before the script/runtime/observation contracts are stable.

## 8. Acceptance criteria

A first end-to-end acceptance test should:
1. Pair one test device explicitly.
2. Dispatch a small declarative task from the PWA.
3. Receive and validate it on the Agent.
4. Capture one user-approved frame.
5. OCR a known on-screen label and return text, confidence, and bounding box.
6. Tap only a predeclared target.
7. Capture a second frame and verify a known state change.
8. Stream step states and final evidence back to the PWA.
9. Cancel a second task and verify that no later step executes.

CI unit tests do not prove MediaProjection, OCR accuracy, Android gesture behavior, or end-to-end network delivery. Those require a real device and explicit acceptance evidence.
