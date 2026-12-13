# Receptionist configuration

Desk JSON is shared by the live receptionist and preview. Apply a profile before
the next call. Names, ringing delay, inter-option delay, area codes, allowlist and
maximum screening turns are validated. Omitted fields use defaults.

```json
{
  "version": 1,
  "personalName": "Ian Cossette",
  "businessName": "Friguls Gutter Cleaning",
  "waitSeconds": 5,
  "ringFirst": true,
  "ringSeconds": 25,
  "screenAreaCodes": ["267", "215", "445"],
  "allowedNumbers": [],
  "maxScreenTurns": 3,
  "recordByDefault": false
}
```

Area-code matches are screening hints, not verified location or spam identity.
Allowlist entries override screening and the reviewed block list. Ordinary callers
ring first; ringFirst=false sends eligible callers directly to the receptionist.
Emergency/short numbers, outgoing calls and concurrent calls bypass automation.

Menu selections 1/2/3 choose personal/business/other message boxes. Business
messages are tagged priority in the Ledger. No input enters screening for at most
maxScreenTurns. Pressing 9 after the recording disclosure grants consent; only then
is voicemail PCM persisted, up to 60 seconds or pound. No-consent and no-input
outcomes store events, not audio. No cloud provider is required for this flow.

Enable receptionist and test mode for an end-to-end test. The confirmation checkbox
is a user attestation scoped to the current firmware, not an automated measurement.
Normal mode requires that attestation and a live Shizuku bridge. Roles, permissions,
OEM audio routing and an offline English TTS voice must also work. If a stream or
TTS fails, the handset regains control and the Ledger records the failure.
