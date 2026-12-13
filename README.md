# OpenStudio

Android receptionist and local PBX candidate, version 1.1.0-rc1. **Handset media is
unverified; this is not a production-certified release.**

The live receptionist now uses the saved Desk profile: ordinary incoming calls
ring for 25 seconds, configured area codes go to bounded screening, and callers
can select 1 (Ian Cossette), 2 (Friguls Gutter Cleaning, priority), or 3 (other).
Selections lead to local message boxes. The caller must press 9 to consent before
any audio is saved; pound ends the message, otherwise recording stops at 60 seconds.
No-input callers get a bounded screening menu and a review entry, never an automatic
block. A reviewed caller can be blocked from the Ledger. The Flow editor and native
PBX remain available, but arbitrary flow graphs are not run by the live receptionist.

## One complete handset test

1. Install **OpenStudio-candidate.apk** (package `dev.openstudio.candidate`). It
   installs alongside the old app, with its own settings, and avoids signing conflicts.
   Do not uninstall the existing app. `OpenStudio-debug.apk` is also provided for
   the original package, but cannot update older builds signed with a different key.
2. In Rules, grant the Phone and Call screening roles and connect Shizuku 13+.
   Install an offline English Android TTS voice. Allow notifications.
3. In Desk, enable receptionist and handset test mode. From a second phone, call
   the handset, leave it ringing for 25 seconds, hear the menu, press 2, then 9,
   leave a message, press pound. Inspect the Ledger and replay the message.
4. Repeat for 1, 3, a configured screened area code, no selection, no consent,
   manual answer, human takeover and caller hangup. Export the Ledger JSON.
5. Only after confirming caller audibility and keypad detection, check the
   firmware-specific confirmation and disable test mode. Disable the receptionist
   if either audio direction fails. A bridge connection alone is never verification.

The phone keeps one cellular call open throughout. Take over restores the handset
microphone; a failed media session restores human control. Additional simultaneous
calls pause automation. Normal outgoing calls are never auto-answered or recorded.

## Audio implementation

Shizuku hosts a permission-checked AudioRecord and AudioTrack. Capture requests
VOICE_DOWNLINK / VOICE_CALL, never substitutes MIC. Uplink requests a public
TYPE_TELEPHONY output using setPreferredDevice and USAGE_MEDIA. No telephony output,
permission denial, or missing duplex stream fails the session. This follows the
routing principle documented in JemRec, without importing its daemon or hidden API
reflection. Some firmware will reject this route; neither track creation nor PCM
write success proves the far end heard it. No synthetic Bluetooth headset is claimed.

Prompts use offline TTS, the WAV's actual sample rate, bounded nonblocking writes,
and explicit errors. Continuous PCM reading supplies DTMF during prompts. Streams,
timers, microphone state and TTS resources are cleaned up on exit. Structured
session events and failures are saved in the local Ledger even when interrupted.

## Build

JDK 17, Gradle 8.9, SDK 35, NDK 27.2.12479018, CMake 3.22.1:

```sh
gradle testDebugUnitTest lintDebug assembleDebug
bash tests/native/run.sh
```

CI uploads the APK and reports per commit. See [validation](docs/VALIDATION.md) and
[configuration](docs/FRONT_DESK.md). The CI candidate key is cached for later builds; it is not an owned production
release key. Unverified OEM media behavior remains a release limitation. Repository-backed source is synchronized through Git;
no Google Drive mirror is asserted by this build.

### Guided handset setup (1.1.0-rc2)
Open **Set up OpenStudio** from any tab. The wizard checks the actual default
phone role, screening role, core permissions and Shizuku state, and offers the
next missing step. Approve each system prompt; returning refreshes status.
Battery exemption is optional. Setup does not activate automatic answering or
certify cellular audio. To revert, select your previous phone app in Android
default app settings.
