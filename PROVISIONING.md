# OpenStudio candidate setup

## Install without removing an existing app

Use `OpenStudio-candidate.apk`, package `dev.openstudio.candidate`, version
1.1.0-rc1. It installs alongside the original OpenStudio and has separate settings.
Do not uninstall the old app to bypass a signing mismatch. The original-package
`OpenStudio-debug.apk` is included for compatible installs, but its signing key
cannot update older builds that used a different certificate.

## Enable the full flow

1. Start Shizuku using its normal wireless-debugging workflow (Shizuku 13+).
2. Open **OpenStudio Candidate → Rules → Connect Shizuku** and authorize this app.
3. In Rules, grant this candidate the **Phone** and **Call screening** roles.
   Accept microphone/notification permissions when requested. For this test use
   Auto or Shizuku audio transport, not the legacy SCO selection.
4. Install an offline English Android text-to-speech voice if none is available.
5. In Desk, enable **receptionist** and **handset test mode**. Leave the firmware
   confirmation unchecked until you have heard and verified the far-end behavior.

## One end-to-end acceptance session

From a second phone, call the handset and leave it unanswered for 25 seconds.
Confirm the caller hears the menu. Press 2, then press 9 after the recording
consent prompt, leave a message, and press pound. The original cellular connection
stays open until the receptionist ends it. Check Ledger for a business-priority
voicemail, replay it, and export JSON containing events and media diagnostics.

In the same acceptance session exercise 1, 3, no input, no consent, a configured
screened area code, manual answer before 25 seconds, takeover, caller hangup,
Shizuku loss/restart and call waiting. Recording must not be saved without key 9.
No-input calls must receive bounded screening and a review entry, not an automatic
block. Call waiting pauses automation and exposes manual answer/resume controls.

After the far end hears prompts and keypad routing works, check the firmware
confirmation and turn off test mode. If either media direction fails, disable the
receptionist and restore the stock Phone role for daily calls. Export the Ledger
failure entry for diagnosis. A successful Shizuku handshake is not a media test.

## Boundaries

This is a tested debug candidate, not a certified production dialer. OEM telephony
routing, Wi-Fi calling, background lifecycle, emergency behavior and accessibility
still require handset acceptance. No hidden API permission bypass, root access or
virtual Bluetooth headset is implemented. The native PBX remains loopback-only
and is not the live receptionist's media route. Legacy Flow graphs are not executed
by the receptionist. SIP credentials and external deployment need separate review.

## Optional read-only diagnostics

From an already-authorized ADB shell or rish session:

```sh
pm path dev.openstudio.candidate
dumpsys package dev.openstudio.candidate
logcat -d -s OpenStudioShizuku:I ShizukuAudio:I AndroidRuntime:E
```

Review logs for personal information before sharing. No call is placed automatically
by the build or verification workflow.
