# OpenStudio handset provisioning

OpenStudio is a native Android app. It is not a browser service and it does not place a second outbound cellular call.

## Build

1. Open the `android` directory in Android Studio (AGP 8.7, JDK 17).
2. Let Gradle sync. The NDK builds `libopenstudio.so` (local PBX, G.711, DTMF).
3. Run on a physical phone with a SIM. `minSdk` is 26 and `targetSdk` is 35.

## Roles and permissions

1. Developer options, Wireless debugging, pair Shizuku with the pairing code, then start Shizuku.
2. In OpenStudio, Rules, tap Bind Shizuku. The bridge runs as the Shizuku shell user and tries `appops` for `CAPTURE_AUDIO_OUTPUT`.
3. Tap Become call screener (`ROLE_CALL_SCREENING`) and Become the phone app (`ROLE_DIALER`). Both are required. Screening can reject or silence. Only the dialer role can answer into the in-app flow.
4. Grant microphone, phone, contacts, notifications, and Bluetooth connect.
5. Tap Ignore battery limits so Doze does not freeze the in-call service.

## Audio transport

- Auto: try the Shizuku voice-downlink path, then Bluetooth SCO, then the speakerphone mixer.
- Shizuku direct: `VOICE_DOWNLINK` capture and a voice-communication uplink track. Many OEMs still block this in the modem DSP.
- Bluetooth SCO: while a machine (IVR or agent) owns the call, `InCallService` sets `ROUTE_BLUETOOTH` and `AudioManager.startBluetoothSco()`. Capture and inject bind to `TYPE_BLUETOOTH_SCO` with echo cancel and noise suppression. If the caller passes the gate, the route switches to earpiece or speaker.
- Pair a headset or a cheap HFP dongle. Rules, Listen for HFP dongle, answers `AT+BRSF`, `AT+CIND`, `AT+CMER`, `AT+VGS`, and `AT+CHUP` on UUID `0000111E-0000-1000-8000-00805F9B34FB`. SCO audio is not the RFCOMM socket.

## Local PBX

The process binds UDP 5060 and registers extensions 1000, 1001, and 1002 on the phone. A softphone on the same LAN registers as 1000 with password 1000. When the flow reaches Ring this phone and 1000 is registered, the app invites that extension, bridges it to the cellular channel inside the process, and keeps the capture path up until one side hangs up. If 1000 is not registered, or the invite fails, Bluetooth SCO is released and the call is handed to the earpiece or speaker. The app never places a second cellular call.

## Ledger

Recordings go to app storage after the disclosure prompt. The ledger stores caller id, attestation, path, transcript, and the SHA-256 of the wav. Export CSV or JSON from the Ledger tab.
