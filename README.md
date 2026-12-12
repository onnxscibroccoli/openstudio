# OpenStudio

Native Android call-screening and local PBX prototype. **Not production ready.**
The current remediation branch fixes Shizuku connection handling and SIP message
parsing; it does not claim verified cellular audio capture or injection. Unused experimental
cellular capture and loopback implementations are removed from the active build;
Shizuku UserService is handshake-only and cellular media requests fail closed.
The Rules screen now includes a user-initiated Bluetooth PCM test using public
Android communication routing APIs; no call is captured by that test.
Call-screening rules can run under the screening role without taking over the dialer.
The flow editor displays readable node titles and named wiring controls.

## Current capabilities

- Shizuku authorization and Binder UserService handshake, with live status,
  permission denial, connection timeout, service death and restart handling.
- Call-screening rules. Audio-dependent actions fall back to normal ringing.
- Local SIP/PBX engine bound only to `127.0.0.1`, with parser and channel tests.
- Flow editor and ledger UI. End-to-end cellular IVR, AI answering, call recording,
  Bluetooth loopback and cellular-to-SIP bridging are **unavailable** until a
  supported duplex transport is implemented and verified on hardware.

`AudioTrack` voice playback is not cellular uplink injection; a Bluetooth headset
microphone is not proof of cellular downlink capture. Shizuku authorization does
not grant the application signature permissions or remove modem restrictions.

## Build and verification

Use JDK 17, Gradle 8.9, Android SDK 35, NDK 27.2.12479018 and CMake 3.22.1.
Open the repository root in Android Studio, or run:

```sh
gradle testDebugUnitTest lintDebug assembleDebug
bash tests/native/run.sh
```

CI uploads an APK artifact identified by its commit only after verification passes.
It does not overwrite the `v1.0.0` release with untested debug builds. Existing
release APKs predate these fixes. Debug APKs are development candidates, not signed
production releases.

See [PROVISIONING.md](PROVISIONING.md) for handset setup and
[docs/VALIDATION.md](docs/VALIDATION.md) for remaining release gates.

See [local front desk configuration](docs/FRONT_DESK.md) for the offline menu preview and JSON schema.

The Dial tab requests ordinary SIM calls through Android Telecom and offers a Bluetooth enable dialog. Live inbound cellular media remains unverified.

See [cellular media feasibility evidence](docs/CELLULAR_MEDIA_RESEARCH.md) for device permissions, research and live release gates.
