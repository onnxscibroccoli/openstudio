# Validation and release gates

Baseline inspected: ebeb0cce5bb9121e8bb6d13b73931f49d4728b33 (2026-12-12).
Candidate updates on fix/shizuku-lifecycle as of 2026-12-13.

## Defects addressed

- Missing ShizukuProvider registration, invalid Android Service declaration for an
  IBinder UserService, missing destroy transaction, and swallowed connection errors.
- Non-reactive connection UI, repeated binding and automatic permission prompts.
- A successful bind being confused with cellular duplex capability. Removed
  unsupported app-ops grants and hidden AudioSystem route calls; disabled automatic
  answering into unsupported transports and silent microphone fallback.
- CRLF SIP parsing stopped at an artificial blank line before reading headers.
- PBX sockets exposed development credentials on all interfaces; now loopback only.
- CI assembled an APK without tests/lint and replaced the same debug release asset.
- Added Content-Length body size cap (64 KiB) and stricter digit/length validation
  in parseSip to reject oversized or malformed payloads early.
- Explicit emergency number (911/112) bypass in screening and CallDirector so
  emergency calls always ring through and are never rejected or auto-answered
  into an unverified transport.
- PrivilegedAudioService uplink now prefers the JemRec-style in-call music path
  (USAGE_MEDIA + CONTENT_TYPE_MUSIC) that audio policy mixes into the modem uplink
  on many Qualcomm devices, with USAGE_VOICE_COMMUNICATION as last-resort fallback.
  lastError() reports the exact path opened. Official Android 13+ getCallUplinkInjectionAudioTrack
  remains a future reflection enhancement. Far-end reach is still unverified on hardware.

## Evidence

- Native parser and channel-lifecycle tests run locally with AddressSanitizer and
  UBSan. Leak detection is disabled only for the local ptrace-hosted environment;
  CI uses the default sanitizer configuration.
- BridgeConnection unit tests cover startup, permission grant/denial, permanent
  denial, duplicate requests/binds, permission revocation, bind exception, timeout,
  late callback, Binder death/restart, and unsupported server.
- Android build/test/lint results must come from the candidate commit's CI run.
- Desktop Commander reconnected on 2026-12-12. The existing handset package
  and Shizuku package are installed; Termux rish responds as UID 2000.
  Termux adb has a libc++ symbol mismatch. No new candidate install or
  OpenStudio permission handshake is yet verified.
- Run 49014843790 compiled and ran unit tests, but reported eight lint errors.
  Removed unsupported signature permissions and unused experimental media code,
  and guarded API 29 screening calls. The next CI run must verify these changes.

## Production blockers

1. Supported, independently verified bidirectional media architecture. Options are
   app-owned SIP/VoIP media or a documented external telephony gateway with PCM/RTP;
   Shizuku/SCO alone is not a cellular uplink implementation. In-call music injection
   is now present but requires handset confirmation that the far end hears the PCM.
2. Complete dialer UI, incoming/outgoing/multiple-call state correlation, emergency
   call behavior, background notification behavior and Android lifecycle coverage.
3. PBX authentication, credential provisioning/rotation, dialog and RTP validation,
   retransmission/interoperability tests and network exposure review.
4. Consent and recording controls enforced on every graph path, bounded streaming
   WAV/hash generation, secure credential storage and retention/deletion controls.
5. Real handset evidence for install/upgrade, denial/revocation, Shizuku restart,
   process death, screen rotation, offline mode, TalkBack, long calls and audio paths.
6. Reproducible release build, signing-key ownership, update compatibility and a
   release candidate QA record. Do not uninstall an existing app to replace its key.

## Primary documentation

- https://github.com/RikkaApps/Shizuku-API (provider, Binder listeners, permissions,
  UserService constructors, version/tag and destroy transaction)
- https://developer.android.com/reference/android/media/AudioManager#startBluetoothSco()
  (asynchronous routing and telephony priority; deprecated API)
- https://developer.android.com/reference/android/Manifest.permission#CAPTURE_AUDIO_OUTPUT
  (not for third-party applications)
- JemRec ARCHITECTURE.md (in-call music greeting injection path used as reference)
