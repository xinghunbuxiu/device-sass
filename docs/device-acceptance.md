# Lixh Device — Physical Device Acceptance

This checklist separates CI verification from Android behavior that can only be validated on a physical device or a representative emulator.

## Build artifact

Use the `lixh-device-debug-apk` artifact from a successful Android CI run. Install it through an explicit developer-controlled path (for example, Android Studio, `adb install`, or the GitHub Actions artifact download). Do not treat CI artifact upload as proof that installation succeeded.

## Test environment record

Record the following with every acceptance run:

- Device manufacturer and model.
- Android release and API level.
- Display resolution, density, and current rotation.
- Lixh Device version / commit SHA.
- Whether Accessibility was already enabled before launch.
- Test date and outcome for each case.

Do not include personal notifications, account data, or unrelated private screen content in screenshots attached to test reports.

## Acceptance cases

### A. Install and capability discovery

1. Install and launch Lixh Device.
2. Confirm device manufacturer/model and Android API level are displayed.
3. Confirm Accessibility is reported as requiring user action while the service is disabled.
4. Tap **Open Accessibility Settings**, enable the Lixh Device service manually, and return to the app.
5. Confirm the capability status refreshes to Ready.
6. Disable the service manually and confirm the status returns to requiring user action.

Pass criteria: status reflects the Android system setting; opening settings never claims that permission was granted.

### B. User-triggered screenshot

1. Enable the Accessibility service as described above.
2. Tap **Capture Screen**.
3. Confirm a screenshot preview appears and its reported dimensions/rotation are plausible.
4. Rotate the device and capture again.
5. Repeat after changing display size or density when the device supports it.

Pass criteria: capture succeeds only while the service is enabled; frame metadata matches the captured bitmap; rotation does not cause a second coordinate rotation. Record unsupported API/device behavior rather than bypassing Android permission controls.

### C. On-device OCR

1. Capture a screen containing a few known Chinese and Latin text strings.
2. Tap **Recognize Text (Chinese)**.
3. Compare recognized strings with visible text.
4. Repeat with different font sizes, contrast, and orientations.

Pass criteria: OCR completes locally, returns text observations, and does not upload screenshots. Record representative accuracy and processing duration; do not claim general accuracy from one screen.

### D. Local task session

1. Ensure Accessibility is enabled.
2. Tap **Run Local Capture Task**.
3. Confirm step events progress through capture and finish.
4. Confirm the terminal result is successful and the completed step count is 2.
5. Run the task again after the previous session completes.

Pass criteria: one session executes once, emits ordered step feedback, releases its screenshot resources, and permits a subsequent session.

### E. Cancellation and lifecycle

1. Start a local task and tap **Cancel Task** while it is running.
2. Confirm cancellation is reported and the UI returns to an enabled start state.
3. Repeat while capture is unavailable (for example, with Accessibility disabled) and verify a stable failure result.
4. Navigate away or destroy the Activity during an active task; confirm no crash and no stale UI callback.

Pass criteria: cancellation is cooperative, the current operation is allowed to finish or time out within its declared bound, and the session closes owned resources exactly once.

## Not covered by this checklist

- Wireless ADB pairing/connect and scrcpy process acceptance.
- ADB-assisted Accessibility enablement.
- Remote device pairing, authenticated task delivery, heartbeat, acknowledgement, or result streaming.
- PWA script authoring or control.
- Cross-network VPN/tunnel behavior.
- End-to-end closed-loop automation against a real target app.

These require separate acceptance plans and must not be inferred from the Android CI result.
