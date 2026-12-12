# OpenStudio development setup

1. Build from the repository root with the toolchain in README.md, or download the
   commit-specific debug artifact from a successful GitHub Actions run.
2. Install on a test device. Preserve any existing installation's data and signing
   identity; do not uninstall to work around a signature mismatch.
3. Start Shizuku using its normal wireless-debugging workflow. This build uses its
   documented provider and UserService APIs and does not require root.
4. Open OpenStudio → Rules → Connect Shizuku. Approve the Shizuku authorization
   prompt. A successful handshake reports the UserService UID (normally 2000 for
   wireless debugging). If denied permanently, allow OpenStudio in Shizuku first.
5. Stop Shizuku and verify the status changes. Restart it and verify automatic
   reconnection. Also test OpenStudio launching before Shizuku, denial, revocation,
   returning from Settings, and rotating/reopening the activity.

## Call roles and audio

The dialer implementation still needs a complete call UI and handset acceptance
checks. Keep the stock phone app as the default for daily use. Use a test device
for role experiments. Call-screening rules that require audio fall back to ringing.
Do not interpret Shizuku Connected as cellular audio capability. This code has no
verified modem uplink transport. No app-ops shell command grants that capability.

SCO routes audio to an actual headset; it does not create an in-process loopback
modem. The experimental RFCOMM control listener has been removed from the UI.
Cellular IVR, recording and AI answering are not enabled by this candidate.

## PBX

SIP and RTP sockets bind to loopback only. Local development extensions retain
prototype credentials and must not be exposed to LAN/Internet. LAN operation needs
credential provisioning, protocol hardening and separate acceptance tests before
it can be enabled. No port forwarding is required for local tests.

## Device diagnostics

These read-only commands can run from an already-authorized ADB shell or rish
session. They do not grant permissions or change the default dialer:

```sh
pm path dev.openstudio
dumpsys package dev.openstudio | grep -A 12 ShizukuProvider
logcat -d -s OpenStudioShizuku:I AndroidRuntime:E
```

Logs must be reviewed locally for sensitive data before sharing.
