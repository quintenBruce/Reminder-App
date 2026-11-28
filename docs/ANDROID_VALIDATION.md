# Android migration validation

## Contextual alert access — 2026-11-28

- Save and spoken confirmation now check notification/channel access first; priority also checks exact alarms and fullscreen access. Enabling a personal priority override uses the same flow, including restoring a shared priority default.
- Denial leaves the operation unsaved. Granting access continues the same account/proposal/version-bound operation once; repeated callbacks are ignored. Pending flows live only in the ViewModel and are not restored after process death.
- Settings has Test notification and Notification settings actions without permission-status rows. Runtime loss produces one deduplicated repair notification, with an in-app recovery action when notifications are blocked. Normal delivery/Done/Snooze remain available where permitted.
- JVM tests: 42 passed, including permission ordering, denial/cancellation, stale operation identity, shared priority persistence and effective per-phone overrides, channel fallback, older Android, and warning deduplication/deep-link identity.
- Debug app and instrumentation APK builds passed; both installed on the connected Samsung SM-S938U. Device UI execution is pending an unlocked screen.
- No backend deployment, new manifest permission, or database migration. Revoking exact-alarm access can cancel Android's scheduled alarms; recovery runs when the app next executes, rather than promising immediate background detection.

## Reminder review and recovery — 2026-11-25

- Replaced the colored confirmation block with a neutral inline review and persistent submission controls, explicit discard confirmation, correction locking, and saved receipts.
- Added failure recovery, proposal expiry handling (existing ten-minute backend lifetime), same-proposal save retry, account/conversation/request guards, and explicit history loading/error states.
- Alert dates and spoken review use the device zone; recurring rules retain their original zone. Upcoming is grouped by local date and attention state. Queued offline actions expose pending sync status.
- Backend/shared tests: 71 passed. TypeScript Functions build passed.
- Android JVM tests: 34 passed, including recovery policy, stale-response identity checks, committed-receipt timing, device-zone changes, grouping, and DST presentation.
- Debug application and instrumentation APKs built. Compose tests cover correction/expiry locking, priority/discard locking, explicit discard choice, receipt loading, and shared deletion labels.
- No connected phone/emulator was available. Instrumentation tests were compiled, not executed; light/dark rendering, large text, keyboard interaction, voice input, live offline reconnection, permission transitions, and two-account delivery still require device acceptance. No Firebase deployment was performed.
- Manual acceptance: create a reminder; correct its time; verify the old proposal cannot be submitted while correction text remains; save and use View reminder. Repeat with an expired review, network loss during save, a shared edit conflict, and history session switching. Check original recurrence zone versus device-local alert times after travel.

## Android friends release — 2026-11-21

- Backend TypeScript build: passed.
- Backend/shared tests: 57 passed, including quota boundaries, auth rejection, username reservation, invitation preview/accept/replay, shared edit conflicts, personal completion/snooze preservation, leaving, and deletion authorization.
- Android JVM tests: 21 passed, including shared identity and personal priority persistence.
- Debug application APK and device-test APK: built successfully. Device tests were compiled, not run on a phone/emulator.
- Firestore transaction tests use a serialized in-memory harness; production contention and deployed rules were not emulator-tested in this session. Rules remain owner-read/server-write with no new client access to top-level collections.
- Live Firebase settings, App Links using the existing debug certificate, and two-phone delivery/permission checks remain before distribution. Follow [FRIENDS_RELEASE_SETUP.md](FRIENDS_RELEASE_SETUP.md).

Earlier validation entries below describe historical versions.

Checked on 2026-11-03. The real Android Firebase configuration was added after
the initial build-only verification; the Android tests and APK builds also pass
with the real configuration.
On the installed Android Studio Panda 4 (2025.3.4), AGP 9.5.0 was incompatible.
The project now pins AGP 9.2.1 and Gradle 9.4.1, and the same Android checks pass.

| Check | Result |
| --- | --- |
| Shared, web, and Functions tests | 65 passed |
| Web TypeScript and Functions builds | Passed |
| Production PWA build | Passed (existing bundle size warning) |
| Android JVM tests | 11 passed: recurrence, DST, account isolation, local actions, and notification deduplication |
| Android debug app APK | Built with real Firebase configuration |
| Compose UI test APK | Built; execution awaits an emulator or phone |
| Firebase Emulator callable contract tests | Pending Firebase emulator and Android app configuration |
| Real Samsung phone acceptance | User reports the app works on phone; alert, offline, and restart checks remain unrecorded |

## Remaining acceptance run

With the real Firebase Android config, verify Google sign-in; a five-minute
reminder and the setup test push; Done and Snooze from both the app and the
notification; a spoken request and spoken readback; an offline local alert and
queued action; reconnect and account sync; a restart; and disabled PWA web push
on the same phone. Record the phone model and Android version, along with any
failure, here when the device is available.

## Material 3 UI refresh (2026-11-05)

Added a custom light and dark theme, clearer Ask and reminder layouts, compact
reminder action menus, and grouped Settings. The reminder card UI test now covers
Done, Snooze, Edit, Conversations, and Delete callbacks. The 11 Android JVM tests
passed; the debug app and UI test APKs built. `connectedDebugAndroidTest` could
not run because no phone or emulator was connected to the build environment.
