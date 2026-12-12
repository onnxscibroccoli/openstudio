# Cellular media feasibility and release gate

## Device evidence (2026-12-12)

SM-A146U, Android 15 / SDK 35, non-root Shizuku shell UID 2000.
The shell package reports CAPTURE_AUDIO_OUTPUT, MODIFY_AUDIO_ROUTING,
MODIFY_PHONE_STATE and BLUETOOTH_PRIVILEGED granted. These are shell permissions,
not grants to the ordinary APK. The HFP AG property is true; the queried HF
property is unset. Bluetooth is ON; the Bluetooth dump shows HeadsetService.
This is not evidence of a functioning local HF endpoint or of working modem PCM.
The app now has a read-only Shizuku remote-permission report.

## Research evidence and alternatives

- Android AudioManager: headset SCO routing is not a virtual headset, and
  telephony has priority. https://developer.android.com/reference/android/media/AudioManager
- Android media input policy: call audio is privileged and is distinct from
  ordinary microphone PCM. https://developer.android.com/media/platform/sharing-audio-input
- Shizuku API: ADB and root privileges are distinct.
  https://github.com/RikkaApps/Shizuku-API
- Stack Overflow's HFP discussion distinguishes the phone AG role from the
  hands-free client role; even the two-device case depends on system support.
  https://stackoverflow.com/questions/68730285/how-can-i-use-the-bluetooth-hfp-profile-in-android-programmatically
- Google Bumble issue 145 documents the distinction between HFP signaling and
  the SCO media plane, including controller-dependent audio transport.
  https://github.com/google/bumble/issues/145
- ShizuCallRecorder reports non-root shell-assisted recording; recording is
  not evidence of transmitting application audio into the cellular call.
  https://github.com/kitsumed/ShizuCallRecorder
- JemRec reports successful local answering on some handsets and distinguishes
  hardware-dependent capture from greeting playback. The Galaxy A14/Android 15
  is not established as supported, nor is continuous full-duplex PBX operation.
  https://github.com/jemcik/JemRec
- CallScoot documents bidirectional HFP media using a separate Linux endpoint.
  This preserves the SIM but needs a second device, contrary to the current
  requirement. https://github.com/efekurucay/callscoot
- Samsung Text Call establishes that OEM-integrated local answering exists, not
  that it provides a third-party media SDK.
  https://www.samsung.com/us/support/answer/ANS10003690/
- XDA searches did not return an accessible, verified same-device implementation.
  A historical local voicemail Tasker thread was located indirectly, but could
  not be opened; its claims are not treated as validated.

## Release gate

Do not label an APK complete based on the permission report, a synthetic PCM
test, Bluetooth radio state, native SIP tests or a simulator. Live acceptance
requires an authorized test call, independently observed receive and transmit
audio, continuous carrier connection, ringback and human takeover, caller
consent before recording, all IVR outcomes and recovery on media loss.
The ordinary dialer must remain usable. No system protections were modified
during this investigation.

## CI finding

Push run 49018584654 succeeded; PR run 49018590909 failed in
kspDebugUnitTestKotlin because Maven Central returned HTTP 429 fetching JUnit
4.13.2, not because of source compilation. Failed jobs were retriggered.
The workflow now allows a bounded retry for the observed 429 condition only.
Actual lint, compiler or test failures remain fatal.

## JemRec comparison

JemRec is Apache-2.0, with separate notices for vendored dependencies.
Reviewed its README, architecture documentation, and published explanation.
The project reports a greeting and local recording on an S23, Honor and
Redmi Note 10T; the A14 is not established. Its answering machine uses
device-dependent privileged system audio paths, not same-handset HFP.
A recorded greeting followed by a voicemail is not proof of simultaneous
independent RX/TX PCM, nor an externally supported PBX media interface.
No upstream code, self-ADB provisioning, hidden routing or protected call
capture implementation was imported.

OpenStudio's PBX now has tested application-owned duplex PCM bridging,
directional prompt injection, and media queue reset on bridge changes.
Those are transport-independent core fixes; they do not validate modem audio.
