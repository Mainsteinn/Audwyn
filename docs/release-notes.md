Bug fixes from three review passes.

- JBL: choosing Off now also turns ambient sound off, and every switch is read back from the headset.
- Qualcomm based earbuds: an old value echoed right after a switch is no longer learned as the new mode, and a damaged frame no longer holds up the ones behind it.
- The Device screen notices a Bluetooth permission granted later, including one granted in system settings.
- Typing EQ values keeps the field above the keyboard.
- Dragging a point on the EQ graph records the right step for Undo.
- Updates from a closed headset connection are ignored, so they can't overwrite the current one.
- The app no longer redraws everything on every settings change; the per-app preset list scrolls on small screens; graph guides follow the chosen scale.
- More robust background service start and a guard for phones without a Bluetooth settings screen.
