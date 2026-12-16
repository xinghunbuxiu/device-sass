# Lixh Device — Desktop ADB Bridge

## Purpose

This document carries the reusable desktop-side ADB and scrcpy work from the historical GameWxQRlogin control-center prototype into Lixh Device.

Reference implementation:
- Repository: https://github.com/xinghunbuxiu/GameWxQRlogin
- Branch: `feature/tauri2-react-control-center`
- Reference commit: `3620276c84326a9a8037e917cfe4578d03fdf89b`
- Main reference files: `desktop/src-tauri/src/main.rs`, `desktop/src/App.tsx`, `desktop/README.md`, `docs/desktop-android-architecture.md`

This is a migration of reusable device-control behavior and design, not a wholesale copy of the old GamePilot/GameWxQRlogin application. Game-specific package IDs, game install/launch/uninstall actions, WeChat login behavior, and old branding are explicitly excluded.

## Architecture decision

Lixh has two distinct execution environments:

1. **Lixh Device (Android Agent)** — runs on the phone; owns Android-native capabilities, user-authorized Accessibility, task execution, device state, and local audit records.
2. **Lixh Desktop (host controller)** — runs on the computer; owns ADB client discovery, USB/Wi-Fi ADB connections, device inventory, scrcpy process lifecycle, and the desktop control UI.

ADB is a **desktop-to-device transport and bootstrap/control channel**, not an Android app library and not the business logic of the Agent. The Android app must not pretend it can start or own the host computer's ADB server.

Shizuku remains a separate optional on-device capability provider. It is not a replacement for desktop ADB and must not be required for ordinary Android features.

## Migrated capability inventory

| Capability | Historical implementation | Lixh migration status |
|---|---|---|
| Locate ADB executable | SDK environment variables and PATH | Implemented in `desktop/adb-bridge`; host integration pending |
| Read ADB version and `devices -l` | Typed Rust command and parsed device snapshot | Implemented in `desktop/adb-bridge`; host integration pending |
| USB device discovery | ADB device inventory | Implemented in `desktop/adb-bridge`; host integration pending |
| Wireless pairing | `adb pair host:port code` | Implemented in `desktop/adb-bridge`; host integration pending |
| Wireless connection | `adb connect host:port` | Implemented in `desktop/adb-bridge`; host integration pending |
| Wireless disconnection | `adb disconnect host:port` | Implemented in `desktop/adb-bridge`; host integration pending |
| Endpoint validation | IPv4/hostname and bracketed IPv6; valid port required | Implemented in `desktop/adb-bridge`; host integration pending |
| Pairing-code handling | Numeric validation; redact code from error text; do not persist | Implemented in `desktop/adb-bridge`; host integration pending |
| Device details | Model, Android version, display resolution, foreground activity | Re-evaluate per Lixh desktop use case |
| scrcpy launch/stop | One child process per ADB serial | Implemented in `desktop/adb-bridge`; host integration pending |
| scrcpy lifecycle sync | Poll process status every 2.5 seconds; detect user-closed window and process exit | Implemented in `desktop/adb-bridge`; host integration pending |
| Arbitrary shell | Not exposed to UI or remote payloads | Explicitly prohibited |

The historical UI also contained game-specific operations. Those are not part of this migration.

## ADB executable discovery

The desktop host should locate ADB in this order:

1. `ANDROID_SDK_ROOT/platform-tools/adb[.exe]`
2. `ANDROID_HOME/platform-tools/adb[.exe]`
3. Executable directories in `PATH`

A configured explicit executable path may be supported later, but must be validated as a file and shown to the user. Do not download or silently install Platform-Tools.

## Wireless ADB workflow

Android Wireless debugging uses two different endpoints:

1. **Pairing endpoint** — temporary IP/port plus the pairing code displayed by Android; invoke `adb pair`.
2. **Connection endpoint** — the separate IP/port displayed by Wireless debugging after pairing; invoke `adb connect`.

Do not reuse the pairing port as the connection port. Pairing success and connection success are separate states. After connection, refresh `adb devices -l` and treat only state `device` as authorized/online. States such as `offline` and `unauthorized` must remain visible and must not be reported as connected.

Endpoint validation requirements:
- Accept IPv4 or DNS hostname with an explicit port.
- Accept IPv6 only in bracketed form, for example `[2001:db8::1]:5555`.
- Reject whitespace, URL schemes, shell metacharacters, missing ports, port zero, invalid ports, and overlong values.
- Pass host, port, and pairing code as individual process arguments; never concatenate a shell command string.
- Do not persist the pairing code. Redact it from errors and diagnostic logs.

## scrcpy lifecycle

scrcpy is an optional desktop-side process that uses an already-authorized ADB transport. It is not installed as a persistent phone-side Agent and does not require Root for its normal screen mirroring/control path.

Requirements:
- Discover scrcpy from an explicit configured path, PATH, and documented OS package-manager locations.
- Never silently download or execute an untrusted binary.
- Start one independently managed scrcpy process per selected device serial.
- Always bind launch to the selected serial; never rely on the default ADB device.
- Track child processes by serial, detect processes that exit on their own, and allow stopping only processes started by this Lixh Desktop instance.
- On desktop shutdown, attempt to terminate only child processes owned by this instance.
- The historical UI polled scrcpy process state every 2.5 seconds. This is process-lifecycle synchronization, not a claim of 2.5-second video latency or real-time device telemetry.

The initial desktop implementation may use a separate scrcpy window. Embedding the video stream into the desktop UI is a separate engineering decision and should not be assumed.

## Remote access and tunneling

ADB over Wi-Fi works on a reachable network. For access across NAT or different networks, a private network/VPN or authenticated tunnel may provide routing. The tunnel must not turn the ADB daemon into a public unauthenticated service.

Security requirements:
- Never expose an ADB TCP port directly to the public Internet.
- Prefer a private overlay/VPN with device and operator identity controls.
- Require explicit Android-side Wireless debugging pairing/authorization; a tunnel does not replace ADB pairing.
- Keep tunnel credentials and pairing codes out of logs.
- Treat a reachable ADB endpoint as a highly privileged device-control surface.
- For future non-ADB remote Agent communication, use a separate authenticated, encrypted, device-bound protocol with scoped operations and audit records. Do not tunnel arbitrary shell commands from cloud task payloads.

## Accessibility enablement through ADB

ADB shell identity can, on supported Android builds, modify secure settings used to enable an installed Accessibility service. A common mechanism is writing the service component to `Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES` and setting `Settings.Secure.ACCESSIBILITY_ENABLED`.

This is **not implemented in the historical desktop branch referenced above** and must be treated as a separately designed Lixh operation. Before implementing it:
- Confirm the exact installed service component and target Android user.
- Require a visible, explicit user action and explain that this changes a sensitive system setting.
- Use a narrowly typed operation; never expose a general `settings put` or arbitrary shell endpoint.
- Read back the resulting settings and independently verify that Android actually enabled/bound the service.
- Handle OEM/version restrictions and failures without claiming success from command exit alone.
- Preserve a user-accessible way to disable the service.

The ordinary in-app Accessibility Settings flow remains available and must not depend on desktop ADB.

## Process execution and command safety

Carry forward the reference implementation's safer process model:
- Use `Command` with a fixed executable and an argument array; no shell interpolation.
- Validate serials and endpoints before process creation.
- Apply bounded timeouts to commands; kill and reap timed-out child processes.
- Drain stdout and stderr without deadlocking on full pipes.
- Return structured outcomes rather than treating empty output as success.
- Keep the supported command set allow-listed and operation-specific.
- Never expose arbitrary shell execution to JavaScript, scripts, MCP, cloud APIs, or remote task payloads.

A future ADB command catalog should model operations such as discovery, pair, connect, disconnect, read-only device inspection, and explicitly reviewed device actions as separate typed operations.

## Lixh repository placement

The Android modules remain Kotlin-only and do not acquire a dependency on Tauri, Rust, or desktop ADB binaries.

When desktop implementation begins, add a separate top-level `desktop/` application (initially Tauri 2 + React/TypeScript, with a Rust host layer if that remains the selected desktop stack). Keep its ADB and scrcpy process management inside the desktop host layer. Keep the phone-side Agent protocol and task contracts in documented, platform-neutral interfaces so the desktop controller does not become coupled to Android UI implementation details.

Suggested desktop responsibilities:
- ADB runtime discovery and device inventory
- USB and Wireless debugging pairing/connect/disconnect
- Device selection and connection diagnostics
- scrcpy process lifecycle
- Explicitly authorized local device operations
- Agent pairing, authenticated heartbeat, task dispatch, result and log viewing (a later milestone)

## Delivery sequence

1. **Architecture and migration record** — completed.
2. **ADB host module** — migrated into `desktop/adb-bridge`: executable discovery, device parsing, endpoint validation, pair/connect/disconnect, bounded process execution, and unit tests.
3. **scrcpy host module** — migrated into the same host library: discovery, per-serial process manager, lifecycle status and process cleanup. Real scrcpy process acceptance remains pending.
4. **Desktop device UI** — device inventory, wireless pairing/connect, mirror controls, truthful connection states.
5. **Android Agent link** — explicit device binding, authenticated heartbeat, typed task protocol, audit log.
6. **Remote connectivity** — private VPN/tunnel design and threat review; never publish raw ADB ports.
7. **ADB-assisted Accessibility enablement** — separate reviewed operation, only after device/version validation and explicit confirmation.

## Validation status

The reusable ADB/scrcpy host primitives exist in `desktop/adb-bridge`: ADB discovery, version/device inventory, wireless pair/connect/disconnect, endpoint and serial validation, bounded process execution, and per-serial scrcpy process ownership. Rust unit tests and a dedicated GitHub Actions workflow are present. The library is not yet wired into a desktop UI or packaged host application. CI for the Android app passed in run #114; this is separate from the Rust bridge workflow and does not validate the desktop library. No real-phone wireless pairing, scrcpy process acceptance, or cross-network tunnel acceptance is claimed. ADB-assisted Accessibility enablement remains design-only in this repository and must be implemented as a narrow, explicitly user-approved operation, not a general shell interface.
