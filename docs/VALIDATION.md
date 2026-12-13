# Candidate verification

Version 1.1.0-rc1 connects the real call session to the receptionist protocol, not
the legacy graph runner. The 25-second timer is canceled on manual answer or call
removal; a session starts only after Telecom reports ACTIVE. Screening decisions
are matched by number with an expiry. Simultaneous calls pause automation.

## Automated coverage

- Receptionist routes 1/2/3; no-input bounded screening; recovery from screening;
  consent/no-consent; invalid input; propagation of media failures.
- WAV format/rate parsing, malformed chunks and odd-byte RIFF padding.
- Existing FrontDesk configuration/state tests, Shizuku lifecycle tests, all native keypad digits/held-key/release tests, and Kotlin noise/silence/single-tone rejection.
- Native PBX regression with AddressSanitizer/UBSan. In the local ptrace sandbox,
  LeakSanitizer cannot execute; local run uses detect_leaks=0. CI retains defaults.
- CI runs Android unit tests, lint and all-ABI debug assembly. Consult the exact
  commit's reports; a previous successful build is not evidence for new changes.

## Handset acceptance (pending)

No device was online in Desktop Commander during this implementation. Confirm
installation/update signature, dialer and screening roles, background foreground-
service launch, offline voice, two-way media, DTMF during and after prompts, all
routes, no-consent/no-input, voicemail playback, hangup, takeover, permission
revocation, Binder death, process death, concurrent calls and TalkBack.

## Remaining production gates

- Real far-end audibility on SM-A146U, both cellular and Wi-Fi calling. Connection,
  AudioTrack initialization, device preference and successful writes are insufficient.
- App lifecycle/dialer UI acceptance on hardware, including call waiting and emergency
  behavior; automation intentionally stops for multiple simultaneous calls.
- Owned durable release signing. CI caches a candidate key; a separate package APK permits testing without uninstalling older, differently signed builds.
- Recording retention/deletion policy, broader PBX interoperability and security review.
  The native PBX is not the live receptionist's media route; no new SIP bridging claim.
- The legacy FlowExecutionEngine is not invoked for live calls. Its experimental
  recording/cloud paths must be independently reviewed before future activation.

## Audio source references

- https://github.com/jemcik/JemRec/blob/main/shellserver/src/com/jemcik/jemrec/shell/GreetingPlayer.java
  (media track explicitly aimed at TYPE_TELEPHONY; no source copied)
- https://developer.android.com/reference/android/media/AudioTrack#setPreferredDevice(android.media.AudioDeviceInfo)
- https://developer.android.com/reference/android/media/AudioRecord
- https://github.com/RikkaApps/Shizuku-API

The SystemApi getCallUplinkInjectionAudioTrack is not a public SDK method and
requires CALL_AUDIO_INTERCEPTION. This candidate uses documented public routing
APIs and does not claim reflection can manufacture that permission.

## Verified build record

- Source commit: `2c9153974b97f4f660af0abdf03b1e1a463ee9b2`.
- GitHub Actions: https://github.com/onnxscibroccoli/openstudio/actions/runs/49059124443
- 28 JUnit tests, zero failures/errors/skips. Native PBX and DTMF sanitizer tests passed.
- Lint: zero errors/fatal issues, 21 warnings (including SDK/dependency updates,
  compatibility and static-context warnings). These were not suppressed for release.
- Both debug variants assembled. Android aapt verified `dev.openstudio.candidate`,
  versionCode 2, versionName 1.1.0-rc1. apksigner verified both signatures.
- Downloaded candidate SHA-256 independently matched the published digest:
  `67a9f4910fd218a60770813bd1f9c0eedfb82a177bc8b2b0275882c532d3de89`.
- Immutable release: https://github.com/onnxscibroccoli/openstudio/releases/tag/candidate-2c9153974b97
- Test reports: artifact `verification-2c9153974b97f4f660af0abdf03b1e1a463ee9b2`.
- No installation or far-end handset test is asserted. This documentation update
  does not change the APK source or invalidate the build record above.

## RC2 onboarding change
RC1 device intent queries showed Samsung Dialer resolving bare ACTION_DIAL,
while both OpenStudio packages resolved only ACTION_DIAL with a tel URI. RC2
adds a separate bare ACTION_DIAL filter, result-aware role requests, guided
setup and permission status. Verify both intent forms and Android's actual
role-holder after user approval; setup completion is not a live media pass.
