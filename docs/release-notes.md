Audwyn can control AirPods.

Only some phones open the Bluetooth channel for that: those with Android 17, Pixel phones with Android 16 and the update of March 2026 or later, and OnePlus, OPPO and realme phones with Android 16. No root is needed. Other phones keep the battery and the EQ as before, and *Try anyway* on the Device tab tries the controls once.

With the controls connected:

- **Off, Transparency, Adaptive and ANC**, in the app, the widget and the Quick Settings tile, per app and when the AirPods connect.
- **Battery to the percent** of each earbud and the case, without the optional permission to scan.
- **Pause when taken out** (in Settings) works with AirPods too.
- **Conversation awareness** turns the music down while you talk.
- **Their own settings:** what pressing and holding does and which modes it goes through, how much Adaptive lets in, noise control with one earbud, personal volume, volume by swiping, the speed of presses and the volume of their tones. You see the ones your AirPods have.

And on every phone where Audwyn can read their battery:

- **The right EQ.** Several models share the name "AirPods Pro". Audwyn finds out which one you have, and picks the EQ measured for it.

This part is new and was built from documentation and recorded messages. If something is off with yours, Tools › Headset report shows what they said, without serial numbers or names.

## Fixes

Reported by an owner who sent recordings, thank you:

- **HONOR Earbuds 3 Pro** lost their ANC strength when the mode was changed in Audwyn. It now remembers the strength and sends it with every mode, also after they were away. If yours lost it already, switching ANC on in Audwyn sets Intelligent until you choose another one in HONOR's app. ([#8](https://github.com/Mainsteinn/Audwyn/issues/8))
- Their wear sensor is read for each earbud, so *Pause when taken out* (in Settings) works with them too.
- **Tribit speakers** such as the StormBox Micro 2 say that they are a headset. Audwyn now treats them as speakers: no noise control, no attempt to connect to controls, and the EQ starts off. ([#9](https://github.com/Mainsteinn/Audwyn/issues/9))

Battery:

- When the connection to a headset's controls was lost for good, the last battery level stayed on the screen, in the notification and in the widget, and was written to the history again and again. The low battery alert never came either. Now the level that Android itself knows takes over.
- The same goes for AirPods and Beats that the phone hasn't heard for ten minutes.

Sound:

- A model picked from the list goes to the headset the list was opened for. It went to another one if that connected while the list was open.
- *Undo* in the message after *Clear* or *Reset* brings back what was cleared, also when something was changed in between. A quick second tap no longer takes back one more step.

Controls:

- After reconnecting over Bluetooth LE, long messages could be cut short.
- The headset report says when the connection to the controls was lost or is being tried again.
