Fixes the crash at launch.

- The widget's background scheduler lost its database setup in release builds, so the app closed before it could open. It now starts normally.
- Widget library updated to Glance 1.2.0 with current WorkManager.
