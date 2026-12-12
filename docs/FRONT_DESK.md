# Local front desk configuration (version 1)

The Desk tab is the default interface. Paste or edit JSON, validate, and apply.
It stores a local profile and provides a foreground, offline TTS menu simulator.
It is **not yet connected to live cellular media or actual voicemail storage**.

Example (omitted properties use defaults):

```json
{
  "version": 1,
  "personalName": "Ian Jules Cossette",
  "businessName": "Jules Gutter Cleaning",
  "waitSeconds": 5,
  "ringFirst": true,
  "ringSeconds": 25,
  "screenAreaCodes": ["267", "215", "445"],
  "allowedNumbers": [],
  "maxScreenTurns": 3,
  "recordByDefault": false
}
```

By default, callers outside the screening area-code list ring the handset for
25 seconds; answering stops the menu, and no answer begins the staged menu.
These are simulated transitions until a live media gateway is connected.
The defaults include PA and CA geographic NPAs. These are screening hints,
not proof of a caller's location or legitimacy. An allowlisted caller overrides
geographic screening. Screened callers retain options 1/2/3 for legitimate
messages; no paid model or network TTS is needed. The prompt bank contains
20 questions, 10 openings and 10 endings (2,000 combinations). The configuration
does not yet control live calls; maxScreenTurns is reserved for the media session.
The preview uses the installed offline English Android TTS voice when available.

Live cellular media requires a supported physical telephony gateway or
an app-owned SIP call. A Bluetooth headset route on the same handset is not
proof of modem duplex PCM access. Never enable automatic answering until
two-way media, consent and voicemail storage are validated.
