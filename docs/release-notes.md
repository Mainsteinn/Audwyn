Fixes found while going through 1.20.0 again.

Headsets:

- Soundcore headphones and earbuds never understood Audwyn, because its messages began with two bytes in the wrong order. Battery and noise control work now, checked against messages recorded from real headsets.
- Newer Sony earbuds, such as the WF-1000XM5, show their battery, and the WH-1000XM5 family has noise control. What the headset answers now decides how Audwyn talks to it.
- Galaxy Buds show their noise mode right after connecting and follow changes made on Buds+ and Buds Live. Galaxy Buds that were given another name are recognised.
- The noise mode on screen is the one the headset is really in. When it refuses a change, for example because it isn't worn, Audwyn asks and shows the answer.
- Turning noise cancelling off and on keeps the strength you had (Nothing, OPPO, OnePlus, realme, Bose and Ugreen).
- Headphones with a single battery show one instead of an earbud (Nothing, Huawei, Honor, Sennheiser, Fast Pair), and headsets without noise control no longer get buttons for it (Nothing Ear (stick) and Ear (open), Redmi Buds Active, Lite and Play, Huawei FreeClip).
- Mode changes made with the buttons of a Jabra headset show in the app.
- An earbud or a case that isn't there no longer counts as an empty battery.
- A headset renamed in Android's Bluetooth settings is recognised by its own name, so its controls and its EQ correction are found.
- When another app holds the headset's control channel, Audwyn tries a few times and then leaves it alone instead of connecting again every few seconds. Retry on the headset's page starts over.
- Turning Bluetooth off clears the headset from the app right away.
- A headset that sends a flood of small messages gets at most 32 answers at a time.

Sound:

- Global mode (Sound › Apps) applied the EQ twice to players that announce their audio. They now hear it once, and an app with its own preset still gets that preset. Global mode also comes back by itself after Android's audio service restarts, with the next change to the EQ.
- A value typed into the EQ could jump back to the old one after Done, and only touching a field could round the values of a preset. Neither happens any more. With a number still being typed, Clear and the bin work, and the number counts first.
- Undo takes back one change at a time. An imported EQ and a template can be undone too, and a template turns the EQ on, like any other preset.
- Choosing another headphone model keeps the custom curve you made.
- Two EQ bands, or bass and treble, can be moved at the same time with two fingers.
- An app's noise control rule also applies when the app already plays as the headset connects, and when you set it while the app plays. The mode no longer switches back and forth between two tracks, and one you chose by hand meanwhile stays. An app can go back to the headset's preset without losing its noise control rule.
- EQ files with decimal commas ("-3,5 dB"), with "2,310 Hz" or saved by a Windows editor are read whole.
- The hearing test and the sound check stop when the headset disconnects or you leave the app, instead of playing on from the phone. The hearing test goes on with the same headset. The microphone test doesn't start during a call.

Battery:

- The battery graph and the time left stopped when a headset kept the same level for more than an hour, or after the phone's clock had been set ahead. Both keep going now, and the time left stays right when one earbud goes into the case.
- One low battery warns once. Before, the warning could come again a moment later, when the earbuds reported their own levels.
- The notification shows the battery once when only the right earbud reports it.
- Settings say so when Android holds the battery warnings back, and link to the place to change it. "Allow" opens the app's settings page when Android no longer shows the permission question.

Everything else:

- With a large system font, on a narrow phone or in a longer language, explanations are no longer cut off and buttons no longer run out of the page.
- Screen readers say what each switch, slider and choice is for and which one is chosen, and Undo waits as long as Android's accessibility settings ask.
- Changing the language also changes the notification, the widget and the tile. The widget names wired headphones as well.
- Listening time survives a phone clock that was wrong for a while, settings survive an interrupted save on Android 9 and 10, and a backup keeps the settings of USB headphones with a long name.
