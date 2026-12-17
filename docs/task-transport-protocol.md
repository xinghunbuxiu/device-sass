# Lixh Device — Task Transport Protocol

## 1. Scope and boundary

This document defines the first remote-control protocol between the Lixh task service and an enrolled Android Agent.

The transport carries declared TaskScript payloads and typed execution events only. It is not a remote shell, generic RPC tunnel, ADB proxy, or arbitrary file-transfer channel.

Responsibilities:
- PWA: author scripts, request dispatch, show device/task state, inspect permitted results.
- Task service: authenticate principals, enforce device ownership and policy, persist task envelopes, coordinate delivery and event ingestion.
- Android Agent: hold device identity, establish outbound authenticated transport, validate every envelope and action locally, execute through TaskSession, emit typed events.
- Artifact storage: store explicitly permitted screenshot artifacts under short-lived, task-scoped authorization.

A server-side approval never bypasses Android permissions or local script validation.

## 2. Non-goals for protocol v1

- Arbitrary shell, Python, JavaScript, or native code execution.
- Raw ADB command forwarding or ADB port exposure.
- Remote activation of Accessibility, Shizuku, MediaProjection, or other Android permissions.
- Silent installation, service startup, or permission grants.
- Unbounded file transfer or arbitrary device filesystem access.
- Remote control while the Agent is offline.
- Treating dispatch as proof of receipt or execution.

## 3. Identity and enrollment

### 3.1 Identity

Each installation receives a cryptographically random deviceId during enrollment. It is an opaque identifier, not an Android ID, serial number, phone number, or hardware fingerprint.

The Agent generates a signing key pair using Android Keystore where supported. The private key never leaves the device. Enrollment binds deviceId, public key and algorithm, account/organization ownership, Agent installation record, enrollment timestamp, and revocation state.

Device model, Android version, and capability inventory are mutable metadata, not identity credentials.

### 3.2 Pairing

1. An authenticated user requests a short-lived pairing challenge.
2. The service returns a high-entropy, single-use code or QR payload, bound to the user's organization and an expiry.
3. The user explicitly enters or scans it in the Agent.
4. The Agent displays the account/organization and requires local confirmation.
5. The Agent submits its public key and proof of possession over TLS.
6. The service consumes the challenge atomically and returns a device-scoped credential.
7. The Agent stores credentials using Android Keystore-backed protection.

Pairing challenges must expire quickly (recommended 5 minutes), be single-use, rate-limited, and invalidated after enrollment. Pairing secrets must never be logged.

The exact UX (QR, short code, or deep link) is an implementation choice; the trust properties are mandatory.

### 3.3 Credential lifecycle

- Credentials are scoped to one device and one organization.
- Credentials can be rotated without changing deviceId.
- Revocation stops new task acceptance once the Agent learns of it.
- Local sign-out clears Lixh credentials and enrollment state, not unrelated user files.
- Re-enrollment creates a new enrollment record and key binding.

## 4. Connection model

The Agent initiates an outbound TLS connection. The service never opens an inbound connection to the phone.

Initial transport: HTTPS for enrollment/credential refresh and WebSocket over TLS for a live task channel. A later HTTPS long-poll adapter may preserve the same message envelope.

Requirements:
- TLS certificate validation is mandatory; no trust-all mode.
- The authenticated connection is bound to device credential and organization.
- The server authorizes every task against current enrollment and policy.
- Heartbeat reports liveness and minimal capability state, not continuous screen content.
- Reconnect uses exponential backoff with jitter and a bounded maximum delay.
- Reconnection resumes from the last acknowledged event cursor.
- Connection loss does not imply that an executing local task was cancelled.
- The Agent must not start a second copy merely because the connection was interrupted.

No fixed host, token, endpoint, or tenant identifier is hardcoded. Deployment/enrollment configuration supplies validated endpoints.

## 5. Common message envelope

All application messages use UTF-8 JSON with a versioned envelope:

    {
      "protocolVersion": 1,
      "messageId": "opaque-unique-id",
      "type": "task.offer",
      "sentAt": "2026-12-16T12:00:00Z",
      "deviceId": "opaque-device-id",
      "payload": {}
    }

Rules:
- protocolVersion is mandatory; unsupported major versions are explicitly rejected.
- messageId is unique within the sender retention window and supports deduplication.
- sentAt is diagnostic metadata, not the sole expiry authority.
- deviceId must match the authenticated connection.
- Unknown message types are rejected, never interpreted as commands.
- Initial JSON control-message limit: 64 KiB.
- IDs and enums are validated against strict allowlists and length bounds.

## 6. Task offer and acknowledgement

A task offer contains an immutable server-issued envelope:

    {
      "taskId": "opaque-task-id",
      "taskVersion": 1,
      "script": {
        "schemaVersion": 1,
        "scriptId": "sample.capture",
        "version": 1,
        "steps": []
      },
      "issuedAt": "2026-12-16T12:00:00Z",
      "expiresAt": "2026-12-16T12:05:00Z",
      "policy": {
        "allowScreenshotArtifacts": false,
        "maxRuntimeMs": 120000
      }
    }

Delivery is at-least-once. The Agent processes offers idempotently by taskId:

1. Validate device binding, expiry, size, script schema, supported actions, and local capability requirements.
2. If taskId is already accepted or terminal, return known status; never execute it again.
3. Persist accepted task identity and state before acknowledging acceptance.
4. Return task.accepted only after durable local acceptance.
5. Start local execution once through TaskSession.
6. If durable local persistence is unavailable, reject rather than claim acceptance.

Acknowledgement types:
- task.received: envelope arrived; no execution promise.
- task.accepted: validated and durably accepted; execution may begin.
- task.rejected: rejected with stable reason code; execution did not start.
- task.started: local execution began.
- task.completed: terminal success.
- task.cancelled: cancellation reached a terminal state.
- task.failed: terminal failure.

The service must not display Running merely because a WebSocket frame was delivered.

## 7. Task lifecycle and idempotency

The remote coordinator owns delivery states; TaskSession owns local execution states.

    PENDING -> OFFERED -> RECEIVED -> ACCEPTED -> RUNNING
       |          |          |          |          |
       +----------+----------+----------+----------+-> REJECTED
       +----------+----------+----------+----------+-> EXPIRED
                                          RUNNING -> SUCCEEDED | FAILED | CANCELLED

Rules:
- Server task transitions are validated and append-only in event history.
- Agent persists taskId, task version, accepted timestamp, local state, and last event sequence.
- Repeated offers return persisted state and never re-run the script.
- Different payload with the same taskId is a protocol/security error.
- A new attempt requires a new taskId; delivery retries do not create new attempts.
- Expiry is checked before acceptance and before execution if execution has not started.
- Once execution starts, runtime deadline governs; transport expiry alone does not kill it.
- task.cancel is typed and scoped to task ownership. The Agent requests cooperative TaskSession cancellation.
- Cancellation-requested and terminal task.cancelled are distinct.
- Cancellation may not interrupt an Android API call already executing; each provider enforces its own bounded timeout.

## 8. Event stream and ordering

The implemented local outbox currently persists task-level lifecycle events:
- task.received
- task.accepted
- task.started
- task.completed
- task.failed
- task.cancelled

Each event includes taskId, device-level eventSequence, occurredAt, and a typed payload. The sequence is assigned transactionally with the task state mutation and is authoritative for the device outbox. Delivery is intended to be at-least-once; the service deduplicates by (deviceId, eventSequence).

The Agent retains lifecycle events in a SQLite outbox until the service acknowledges a contiguous device-level cursor. On reconnect it will retransmit events with sequence greater than the persisted acknowledgement cursor. Duplicate events are harmless; conflicting payloads for an existing sequence are rejected. Local batch reads are bounded; outbox compaction/retention policy remains a separate implementation task.

Step-level events (step.started, step.completed, step.failed) and task.progress are defined as future event types; they are not yet persisted in this outbox. Wall-clock ordering across devices is not required. Sequence order is authoritative within a device.

## 9. Screenshot artifacts

Screenshots are never embedded as base64 in WebSocket JSON events.

When policy permits an image:
1. Agent requests artifact authorization with task/step identity, MIME type, dimensions, byte length, and content hash.
2. Service returns a short-lived, single-object upload capability scoped to device, task, step, and content type.
3. Agent uploads only that object over HTTPS.
4. Service verifies size, MIME signature, hash, task ownership, and expiry.
5. Agent emits artifact.uploaded with the server artifact ID.
6. Service applies retention and access-control policy.

Initial limits should be conservative and configurable (example: 5 MiB per image and a small per-task count). Reject oversized or unexpected content. Screenshot upload is disabled by default; task policy must explicitly enable it. The Agent must show that task screenshots may be transmitted.

## 10. Security and privacy controls

- TLS and device authentication on every connection.
- Device-to-organization binding checked for every task and artifact.
- Strict JSON schema, allowlisted actions, bounded payloads, timeouts, retries, and runtime.
- No arbitrary command, code, URL navigation, or file path action in protocol v1.
- No implicit permission prompts or permission escalation.
- Screenshot upload disabled by default and explicitly policy-gated.
- Redact credentials, pairing codes, OCR content, and sensitive payloads from operational logs.
- Audit enrollment, revocation, dispatch, acceptance/rejection, cancellation, artifact authorization, and terminal results.
- Rate-limit pairing, connections, dispatch, and artifact upload.
- Keep a bounded local task/event journal so network failure does not erase execution truth.
- Treat server content as untrusted; local validation is mandatory.

## 11. First implementation slice

Implement in this order, without creating a broad framework:

1. DeviceIdentityStore: device ID and Keystore-backed key/credential references.
2. TransportEnvelope and strict codec: version, message ID, type allowlist, bounded JSON.
3. TaskOfferValidator: device binding, expiry, payload size, TaskScript codec, capability preconditions.
4. TaskInbox: durable idempotency record keyed by task ID and payload hash.
5. TaskEventOutbox: transactionally persisted ordered lifecycle events and acknowledgement cursor (local persistence implemented).
6. DeviceTransport: outbound authenticated connection, heartbeat, reconnect, typed message dispatch.
7. TaskSessionCoordinator: bridge accepted offers to TaskSession exactly once and route typed cancellation.
8. Screenshot artifact upload as a separate opt-in slice after the event channel is stable.

Each slice needs unit tests and explicit persistence failure behavior. Do not implement PWA screens until the device/service contract and a testable transport simulator exist.

## 12. Acceptance criteria for protocol v1

- Unenrolled or revoked device cannot receive or execute tasks.
- Pairing challenge is single-use, expires, and is never logged.
- Device rejects mismatched device ID, expired offer, unknown action, malformed schema, oversized payload, and unsupported protocol version.
- Duplicate task offer never causes duplicate execution.
- Same task ID with different payload is rejected.
- Service distinguishes received, accepted, started, and terminal result.
- Connection loss does not duplicate or silently cancel local execution.
- Reconnect replays only unacknowledged events; duplicate delivery is harmless.
- Cancellation request and terminal cancellation are separate events.
- Screenshot upload is impossible unless explicitly allowed by task policy.
- No arbitrary shell/code execution path exists.


## Android task offer acceptance (implemented)

The Agent validates a task.offer payload before storing it. The strict v1 payload contains only taskId, deviceId, expiresAt, maxRuntimeMs, and script. The device ID must match the enrolled device ID. Expiry must be in the future and no more than 24 hours ahead. Runtime is limited to 1 second through 30 minutes. The script is decoded by the existing strict TaskScriptJsonCodec. Payloads over 64 KiB are rejected.

The offer is canonicalized (object keys sorted recursively) and SHA-256 hashed before it enters the inbox. Reuse of a task ID with the same hash is idempotent; reuse with a different hash is a protocol conflict.

The SQLite inbox persists RECEIVED, ACCEPTED, STARTED, and terminal states. The caller must commit ACCEPTED before sending task.accepted, and commit STARTED before invoking the local executor. On Agent process startup, recoverInterruptedTasks() changes persisted STARTED tasks to INTERRUPTED; they are not automatically replayed. This provides durable acceptance and duplicate suppression, not exactly-once execution across process crashes.

The current `TaskSessionCoordinator` now connects the strict offer validator, SQLite inbox, and local `TaskSession`:

- `receive(payloadJson)` parses and validates an untrusted JSON offer, then persists it idempotently. Repeated task IDs with the same canonical hash return the existing record; a different hash is a conflict.
- `acceptAndStart(taskId)` revalidates the persisted canonical payload and its hash before acting. RECEIVED is committed as ACCEPTED before the session is prepared; STARTED is committed before the local action executor is invoked.
- An ACCEPTED task can resume after process death because execution is guaranteed not to begin until STARTED is committed. An expired RECEIVED or ACCEPTED task is transitioned to EXPIRED instead of starting.
- A STARTED task recovered after process death becomes INTERRUPTED and is never automatically replayed. This avoids duplicating external UI actions whose completion cannot be known after a crash.
- TaskSession receives the offer's maxRuntimeMs as a monotonic total execution deadline. Each provider receives the lesser of its step timeout and remaining task budget.
- Cancellation is cooperative. Terminal state is persisted after the local session completes; if terminal persistence fails, the durable STARTED row remains eligible for startup recovery as INTERRUPTED.
- The coordinator exposes a local observer callback only after state persistence. It does not send network acknowledgements, and observer callbacks are not a durable event outbox.

The coordinator is covered by JVM lifecycle tests for successful execution, duplicate delivery, expiry before acceptance, safe resumption from ACCEPTED, and non-replay of INTERRUPTED tasks. It is not yet wired to Android App startup or a network transport. Do not enable remote dispatch until device enrollment, authenticated transport, durable event outbox/replay, and startup recovery wiring are implemented and validated.


## Android durable lifecycle outbox (implemented locally)

The Android SQLite store writes each task state mutation and its corresponding lifecycle event in the same database transaction. A failed event insert rolls back the state mutation; duplicate task offers do not append a second RECEIVED event.

The local outbox assigns a monotonically increasing device-level sequence, stores typed event envelopes for received, accepted, started, completed, failed, and cancelled transitions, and persists an acknowledgement cursor. Startup recovery also commits the STARTED-to-INTERRUPTED transition and its failure event atomically. Terminal events carry the execution result code when available.

The API exposes bounded pending-event batches and a monotonic acknowledge-through operation. It does not yet send events to a server, authenticate acknowledgements, compact acknowledged history, or apply a bounded retention policy. Do not treat the local cursor as a server acknowledgement until the authenticated DeviceTransport validates and persists that server response.
