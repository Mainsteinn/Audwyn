Fixes from an outside code review.

- Nothing, Qualcomm GAIA and older GAIA earbuds: frame checksums are now verified, as the README says.
- Huawei, Soundcore and OPPO/OnePlus/realme: a damaged frame no longer swallows the good one right behind it.
- Sony: an unanswered command is sent once more before moving on.
- Qualcomm GAIA: a button press during a mode switch can no longer teach the app a wrong mode.
- Bose QC35 class: a disabled noise cancelling shows as Transparency instead of nothing.
- Connection report: the headset address stays hidden even at the edge of a long or split message; times use a dot in every language.
- Switching headsets stops a pending connection attempt at once.
- Hearing test: the system-wide EQ steps aside while tones play, and results count only loss beyond the normal sensitivity curve (ISO 226), so normal ears no longer get extra bass.
- EQ: Undo also brings back the preset you were on; importing a file no longer runs on the main thread; bass and treble no longer lower the volume twice.
- Smaller fixes: the noise tile shows the new mode at once, the battery chart and notification estimate refresh on their own, the mic test waits for the headset's call link, the hearing tone stops without freezing the screen, model names with lowercase ids match.
