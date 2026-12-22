Audwyn no longer asks for notification access, the permission that made Play Protect block the install in some countries.

- New OLED theme in Settings › Appearance: pure black with neutral greys instead of navy, in the app and its widget. Light, dark and OLED share one slider, and following the phone is a switch below it.
- Listening time works without any special permission. Players that don't announce themselves are counted together as other apps, so the split per app is approximate. The widget no longer shows the song that is playing.
- With a Bluetooth device and wired headphones both connected, the EQ follows the one that really plays (Android 13 and newer), and the Device screen shows which one that is.
- When the headset's controls drop or don't answer, Try again starts them over. If Android lists no services for a headset, Audwyn asks for them once.
- The headset in use can be reset to defaults in Settings › Headsets. Others can still be forgotten.
- The hearing test warns before it starts when the media volume is at 75% or more.
- Left and right are marked with L and R under the battery rings, and the case has a new icon.
- Less work at start-up: histories load in the background, and other measurements are read only when needed.

Also new since 1.18.0, from two code reviews:

- Noise control and headset settings are sent in the background, so a congested Bluetooth link can't freeze the screen.
- The microphone test always hands the audio route back, and no longer records the phone's own microphone when the headset's doesn't open.
- The hearing test survives quick double taps and turning the phone, and its tone stops with the last answer.
- Time left works again after a break, and low battery alerts fire when turned on late.
- JBL: partial battery and noise updates are read correctly. Sony: charging shows on single-battery headphones. LDAC no longer shows a bit rate the phone didn't report.
- Graphs and model search do less work.
- The headset report hides Bluetooth addresses in every form.
