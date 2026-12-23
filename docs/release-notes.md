Fixes found while going through 1.20.0 again.

- Global mode (Sound › Apps) applied the EQ twice to players that announce their audio. They now hear it once, and an app with its own preset still gets that preset.
- A value typed into the EQ could jump back to the old one after Done, and only touching a field could round the values of a preset. Neither happens any more.
- The battery graph and the time left stopped when a headset kept the same level for more than an hour, or after the phone's clock had been set ahead. Both keep going now.
- The notification shows the battery once when only the right earbud reports it.
- "Allow" opens the app's settings page when Android no longer shows the permission question.
- A headset that sends a flood of small messages gets at most 32 answers at a time.
- With a number still being typed in the parametric EQ, Clear and the bin put the filters back, and the number could end up in the next filter. The number now counts first, and what you delete stays deleted.
- When another app holds the headset's control channel, Audwyn tries a few times and then leaves it alone instead of connecting again every few seconds. Retry on the headset's page starts over.
- Turning Bluetooth off clears the headset from the app right away.
- With a large system font, on a narrow phone or in a longer language, explanations are no longer cut off and buttons no longer run out of the page.
- Changing the language also changes the notification, the widget and the tile. The widget names wired headphones as well.
