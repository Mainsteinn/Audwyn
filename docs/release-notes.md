Fixes from another look at the whole app.

Battery:

- When the connection to a headset's controls was lost for good, the last battery level stayed on the screen, in the notification and in the widget, and was written to the history again and again. The low battery alert never came either. Now the level that Android itself knows takes over.
- The same goes for AirPods and Beats that the phone hasn't heard for ten minutes.

Sound:

- A model picked from the list goes to the headset the list was opened for. It went to another one if that connected while the list was open.
- *Undo* in the message after *Clear* or *Reset* brings back what was cleared, also when something was changed in between. A quick second tap no longer takes back one more step.

Controls:

- After reconnecting over Bluetooth LE, long messages could be cut short.
- The headset report says when the connection to the controls was lost or is being tried again.
