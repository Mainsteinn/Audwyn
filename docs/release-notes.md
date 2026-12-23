Fixes found while going through 1.20.0 again.

- Global mode (Sound › Apps) applied the EQ twice to players that announce their audio. They now hear it once, and an app with its own preset still gets that preset.
- A value typed into the EQ could jump back to the old one after Done, and only touching a field could round the values of a preset. Neither happens any more.
- The battery graph and the time left stopped when a headset kept the same level for more than an hour, or after the phone's clock had been set ahead. Both keep going now.
- The notification shows the battery once when only the right earbud reports it.
- "Allow" opens the app's settings page when Android no longer shows the permission question.
- A headset that sends a flood of small messages gets at most 32 answers at a time.
