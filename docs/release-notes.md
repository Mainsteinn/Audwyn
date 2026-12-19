Fixes and performance after a full review.

- The EQ is no longer re-applied every time the headset reports its battery or noise mode, which saves battery while music plays.
- Matching a new headset to its preset no longer runs on the main thread, so the first connection doesn't stutter.
- Bluetooth connections that give up no longer leave a background thread running.
- Bluetooth LE writes check the right status codes on Android 13 and later.
- Per-app noise control keeps a bounded list of players.
- A damaged hearing profile (for example from an edited backup) is ignored instead of crashing the EQ.
