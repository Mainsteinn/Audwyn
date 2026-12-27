<p align="center"><img src="docs/banner.webp" alt="Audwyn: one app for all your wireless headphones"></p>

<p align="center">
  <b><a href="https://github.com/Mainsteinn/Audwyn/releases/latest">Download the APK</a></b> ·
  <a href="#features">Features</a> ·
  <a href="#supported-headphones">Supported headphones</a> ·
  <a href="#getting-started">Getting started</a> ·
  <a href="#security-checks">Security</a> ·
  <a href="#privacy">Privacy</a>
</p>

<p align="center">
  <a href="https://github.com/Mainsteinn/Audwyn/releases/latest"><img alt="Latest release" src="https://img.shields.io/github/v/release/Mainsteinn/Audwyn?color=1F3A5F&label=release"></a>
  <img alt="Android 9+" src="https://img.shields.io/badge/Android-9%2B-1F3A5F">
  <img alt="6,032 headphone models" src="https://img.shields.io/badge/headphone%20models-6%2C032-4F86C6">
  <img alt="License GPL-3.0" src="https://img.shields.io/badge/license-GPL--3.0-6B7686">
</p>

Audwyn recognises your headphones when they connect, loads a measured EQ for that model, and brings battery and noise control of many brands into one place. It has no internet permission, so everything stays on your phone.

<p align="center"><img src="docs/video.webp" width="800" alt="Audwyn in 34 seconds: battery, noise control, measured EQ, tools and themes"><br><sub><a href="https://github.com/Mainsteinn/Audwyn/raw/main/docs/audwyn.mp4">Download the video with sound</a> (MP4, 5 MB)</sub></p>

<p align="center"><img src="docs/screenshots/themes.webp" alt="The Device screen in the light, dark and OLED themes: battery of each earbud and the case, noise control and the equalizer"></p>

## Features

### Sound

- **Measured EQ for 6,032 models** from the [AutoEq](https://github.com/jaakkopasanen/AutoEq) project, matched by name when your headphones connect.
- **Your own curve**, with ten simple sliders or full parametric control. Save it by name, compare with a held A/B button, import and export. Filters can act on one ear or both.
- **Night mode** that evens out loud and quiet parts, by hand, from its tile or by the clock.
- **Hearing test**: three minutes, then a gentle correction for each ear.
- **Presets per app**, and a separate profile for every headset, wired ones and USB-C DACs included.

<p align="center"><img src="docs/screenshots/sound.webp" alt="Measured EQ, the ten-band editor and the hearing test"></p>

### Headset

- **Battery** of each earbud and the case on [supported brands](#supported-headphones), AirPods and many Beats included, with a graph, time left and low battery alerts.
- **Off, Transparency and ANC**, and Adaptive on AirPods that have it, from the app, a home screen widget or a Quick Settings tile.
- **Codec** in use, with sample rate and bit rate.
- **Extras** where the headset offers them: find my earbuds, touch lock, adaptive and wind ANC, pause when taken out, conversation awareness on AirPods.

### Every day

- **Listening time** per day, app and headset. Optional, and no special permission needed.
- **Sleep timer**: roll to any time up to 3:59. The music fades out, pauses, and your volume comes back.
- **Sound check and microphone test**, to hear what your headphones and your callers hear.
- **Basic view** with only the everyday controls, or everything at once.
- **Backup** of all settings in one file, for a reinstall or a new phone.
- **Light, dark and pure black OLED themes**, or your wallpaper's colours.
- **English, German, Turkish and French.**

<p align="center"><img src="docs/screenshots/tools.webp" alt="The Tools tab, the sleep timer with its hour and minute wheels, and the sound check playing on the left"></p>

<p align="center"><img src="docs/screenshots/everyday.webp" alt="Listening time per day and app, the basic view, and backup and restore"></p>

<details>
<summary><b>Every feature in detail</b></summary>

| | |
|---|---|
| **Knows your model** | When headphones connect, Audwyn reads their name, finds the model among 6,032 measured headphones and loads its EQ. You can search and pick another one at any time, and switch between other measurements of the same model (2,817 extra from other sources and rigs). |
| **Measured EQ** | Presets come from the [AutoEq](https://github.com/jaakkopasanen/AutoEq) project, built from measurements by oratory1990, crinacle, Rtings and others, so the sound moves toward a neutral, research-based target. A Strength slider plays anywhere from none to all of the correction. |
| **Easy custom EQ** | Simple mode gives you ten band sliders and ready templates (Bass boost, V-shape, Vocal, Bright, Warm, Podcast, Low volume, Less harsh, Gaming). Save your own curves by name (Home, Bus, Gym) and switch between them. Advanced mode lets you drag points or type each filter's frequency, gain and Q, works on both ears or just one, and shows the 40 bands the processor really plays. Hold A/B to hear the music without EQ. Bass, treble, tilt and left/right balance sit on top of any curve, dynamic loudness adds bass back as you turn the volume down, and night mode evens out loud and quiet parts, by hand, from its Quick Settings tile or by the clock when the headset connects. The limiter's level is yours to set. A small graph stays pinned at the top while you edit. |
| **Import and export** | Share your EQ as Equalizer APO parametric text or GraphicEQ, or a headset's whole sound profile as readable text, and import any of them from a file or the clipboard. Curves for one ear use Equalizer APO's `Channel:` lines, and Poweramp Equalizer presets (JSON) can be read too. |
| **Listening time** | Optional and off until you turn it on: minutes per day over the last 7 or 30 days, which apps you listen with most and on which headset. Only durations are stored, never song names, for 30 days on the phone. It needs no permission: Android tells apps whether media is playing, and players that announce themselves are listed by name; the rest count as other apps. |
| **Hearing test** | A three-minute test plays tones (steady or beeping) in each ear and adds a gentle correction for what you hear less well, compared with normal hearing. Each headset keeps its own result; you can step back a tone and preview the corrected EQ before saving. A sound check plays left, right, in-phase and out-of-phase tones and a 20 Hz–20 kHz sweep that can drop a cut on a harsh peak. |
| **Battery** | Headset battery on every model that reports it, and each earbud plus the case on supported brands, each in its own ring that also shows whether the earbud is in your ear, on headsets that report it reliably. AirPods and Beats with Apple's chip announce theirs in steps of ten percent, which Audwyn can read on Android 12 and newer once you allow the optional Nearby devices permission; [where their controls connect](#airpods-and-beats), you see it to the percent. A 24-hour graph, an estimate of the time left, low battery alerts (for the case too, if you like), colour-coded levels and, if you like, the battery on the lock screen. |
| **Noise control** | Off, Transparency and ANC with one tap, and Adaptive on AirPods that have it, with the familiar Android icons, from the app, the widget or a Quick Settings tile, over classic Bluetooth or Bluetooth LE. |
| **Codec** | Shows the Bluetooth codec, sample rate and bit rate in use: SBC, AAC, aptX, aptX HD, LDAC, LC3, or what the phone calls its own, such as LHDC. Headsets on Bluetooth LE Audio are recognised on Android 13 and newer. |
| **A profile per headset** | Every headset keeps its own EQ and switches automatically when it connects. Give each a name of your own, or copy the sound of one to another. With two headsets connected, pick which one to control. Wired headphones and USB-C DACs get profiles too, and saved headsets can be edited while they're away. With a Bluetooth device and wired headphones both connected, the EQ follows the one that plays (Android 13 and newer). Each can set the media volume and, on Bluetooth headsets that allow it, noise control when it connects. |
| **Per app** | Different presets and noise control for your music player, podcasts and video; the noise mode goes back when the app stops. |
| **Headset controls** | Extra settings where the headset offers them: find my earbuds, the earbuds' own EQ and touch lock on Galaxy Buds, standard, adaptive or wind ANC on Qualcomm based earbuds. Firmware version and Android's spatial audio state are shown too. |
| **AirPods settings** | On [phones that can open their controls](#airpods-and-beats): conversation awareness, which turns the music down while you talk, how much of your surroundings Adaptive lets in, what pressing and holding does and which modes it goes through, noise control with one earbud, personal volume, volume by swiping, the speed of presses, and how loud their tones are. You see the ones your AirPods have. |
| **The right AirPods** | Three different models call themselves "AirPods Pro". Audwyn finds out which one you have and picks the EQ measured for it, where there is one. |
| **Pause when taken out** | Music pauses when both earbuds come out and resumes when one goes back in, on headsets that report it: Galaxy Buds, HONOR Earbuds 3 Pro, and AirPods whose controls are connected. |
| **Four tabs** | Device shows everything at a glance. Sound holds the EQ in Adjust, Tone, Presets and Apps. Tools gathers listening time, the hearing test, sound check, microphone test, battery history, headset report and backup. Settings is grouped into short pages, with a light, dark or pure black OLED theme, or the phone's own. The curve glides between presets, and clearing filters, resetting bands or deleting a preset can be undone for a few seconds. |
| **Backup** | Save every setting to a file and restore it after a reinstall or on a new phone. You see what a backup holds before it replaces anything. |
| **Sleep timer** | Roll the hours and minutes to any time up to 3:59, or tap a usual one. At the end the music fades over five seconds, pauses, and the volume returns to where it was. The notification shows the minutes left. |
| **Basic or advanced** | New installs choose once, and Settings switches at any time. Basic hides filters, limiter, app rules and other detailed settings; what you set there keeps working. |
| **Microphone test** | Records five seconds through the headset microphone and plays them back, as often as you like, so you hear what callers hear. Nothing is saved. |
| **Your language** | English, German, Turkish and French. Audwyn follows the phone's language, and on Android 13 and newer you can pick its language separately in Settings › Appearance › Language. |
| **Widget and tiles** | Battery, charging, noise control and an EQ switch on the home screen in light, dark, OLED black or your wallpaper colours; the larger size adds one-tap presets, and there is a one-row size too. EQ, night mode and noise control in Quick Settings. |
| **Works with the maker's app** | Only one app can use a headset's controls at a time. Turn on *Share with the headset's own app* and Audwyn uses them only while it is open, so the maker's app or the phone's own earbud settings can connect the rest of the time. On OnePlus, OPPO and realme phones, which have such settings, it is on from the start for their earbuds. |

</details>

## Supported headphones

| | EQ and model | Battery | Earbuds and case | Noise control |
|---|:-:|:-:|:-:|:-:|
| Any Bluetooth headphones | ✓ | when reported | | |
| Sony (WH/WF-1000X series, LinkBuds, ULT and others) | ✓ | ✓ | ✓ | ✓ |
| Samsung Galaxy Buds, Buds+, Live, Pro, Buds2, Buds2 Pro, FE, Buds3, Buds3 Pro | ✓ | ✓ | ✓ | ✓ |
| Xiaomi / Redmi, Nothing / CMF, Soundcore, OPPO / OnePlus / realme, Huawei / Honor, Sennheiser | ✓ | ✓ | ✓ | ✓ |
| Moondrop and other Qualcomm based earbuds (EarFun, Soundpeats, FiiO, Edifier and more) | ✓ | ✓ | ✓ | ✓ |
| JBL (Tune, Live, Vibe, Wave, Tour and Endurance models from 2023 on), over Bluetooth LE | ✓ | ✓ | earbuds | ✓ |
| Bose (QC35, NC 700), Jabra, Ugreen, Baseus, 1MORE | ✓ | ✓ | when reported | ✓ |
| AirPods, and Beats with Apple's chip | ✓ | ✓ | ✓ | [on some phones](#airpods-and-beats) |

Support depends on each model's firmware. If something is missing or doesn't work for yours, Tools › Headset report › Share report sends the messages the headset exchanged (never its address) and the phone's model, so it can be fixed. Open a [headset report](../../issues/new?template=headset-report.yml) issue with it; `tools/log_diff.py` shows which bytes changed around each step you marked.

Brand protocols come from open documentation and open-source projects, and more brands are added over time.

### AirPods and Beats

The EQ works on every phone, and the battery on every phone with Android 12 or newer. Noise control, the battery to the percent, the wear sensor and the AirPods' own settings go through a Bluetooth channel that most phones close halfway. According to the LibrePods project, which found out why, it opens on:

- phones with **Android 17**, where Google corrected it for every maker,
- **Pixel** phones with Android 16, the update of March 2026 or later and the latest Google Play system update,
- **OnePlus, OPPO and realme** phones with OxygenOS 16, ColorOS 16 or realme UI 7.

On other phones Audwyn leaves the channel alone. *Try anyway* on the Device tab tries it once; if it works, Audwyn remembers that. Nothing needs root, and nothing on the phone is changed.

Android has no official way to open this channel, so an update of Android could close it. Not possible without root: the hearing aid, tuning transparency, and switching between devices by themselves. The controls of AirPods are new in Audwyn and were built from documentation and recorded messages, and Beats are tried the same way. If something is off or missing, a headset report helps.

## Getting started

1. Download `Audwyn-X.Y.Z.apk` from the [latest release](https://github.com/Mainsteinn/Audwyn/releases/latest) and open it. Android asks once to allow installs from your browser or file manager.
2. Open Audwyn and allow **Nearby devices** so it can see your headphones. Notifications are optional: they show the status and battery alerts.
3. Connect your headphones. Audwyn finds the model and turns on its measured EQ; switch it off or pick another preset on the Sound tab.

To hear about new versions, open the repository on GitHub, choose **Watch › Custom › Releases**, and GitHub tells you when one comes out. In the app, Settings › Check for updates opens the latest release (Audwyn itself never goes online).

With [Obtainium](https://github.com/ImranR98/Obtainium), add `https://github.com/Mainsteinn/Audwyn` as an app: it follows the GitHub releases and installs the same signed APK.

New versions install over the old one and keep your settings. Before a reinstall, Tools › Back up and restore saves everything to a file.

Coming from Tunelace (the app's earlier name)? Audwyn installs as a separate app. Back up your settings in Tunelace, restore the file in Audwyn, then uninstall Tunelace.

<details>
<summary>Check the APK</summary>

Every release is signed with the same key. Its SHA-256 certificate fingerprint is:

```
c6:98:b1:68:ff:94:be:b9:1e:e8:92:cf:15:96:f0:fd:34:a7:47:52:98:87:b0:ea:76:34:cc:2b:15:8e:8a:7f
```

Compare it with `apksigner verify --print-certs Audwyn-X.Y.Z.apk`, or with the certificate shown by an app such as AppVerifier.

</details>

<details>
<summary>Build from source</summary>

You need JDK 21 and the Android SDK (platform 37.1).

```
git clone https://github.com/Mainsteinn/Audwyn.git
cd Audwyn
./gradlew :app:assembleDebug
```

The APK is in `app/build/outputs/apk/debug/`. A release build without the signing key stays unsigned. `./gradlew :app:testDebugUnitTest` runs the tests.

</details>

<details>
<summary>F-Droid and IzzyOnDroid</summary>

Audwyn isn't in either catalogue yet, but the repository is laid out for them: GPL-3.0-or-later, only open-source dependencies, no internet permission, no trackers, store texts under `fastlane/metadata/android/`, and one signed, tagged release per version, built from this source by GitHub Actions. Nobody has verified yet that a separate build matches it byte for byte.

</details>

## Security checks

<p>
  <a href="https://scorecard.dev/viewer/?uri=github.com/Mainsteinn/Audwyn"><img alt="OpenSSF Scorecard" src="https://api.scorecard.dev/projects/github.com/Mainsteinn/Audwyn/badge"></a>
  <a href="https://www.bestpractices.dev/projects/18461"><img alt="OpenSSF Best Practices" src="https://www.bestpractices.dev/projects/18461/badge"></a>
  <a href="https://github.com/Mainsteinn/Audwyn/actions/workflows/lint.yml"><img alt="Lint" src="https://github.com/Mainsteinn/Audwyn/actions/workflows/lint.yml/badge.svg"></a>
</p>

You don't have to take the APK on trust:

- **Built in the open.** Every release APK is built from this repository by [GitHub Actions](https://github.com/Mainsteinn/Audwyn/actions/workflows/android.yml), not on a personal computer, and carries a signed build provenance attestation, also attached to the release as `Audwyn-X.Y.Z.intoto.jsonl`. `gh attestation verify Audwyn-X.Y.Z.apk -R Mainsteinn/Audwyn` proves which commit and workflow produced your file.
- **VirusTotal.** Each release APK is scanned by VirusTotal's antivirus engines after it is published and again every Monday. The result and a link to the full report are at the end of the [release notes](https://github.com/Mainsteinn/Audwyn/releases/latest).
- **Static analysis.** Android lint, with its security checks, runs on every change and once a week; findings go to GitHub code scanning. The unit tests run before every build, and every headset protocol parser is fuzzed with [Jazzer](https://github.com/CodeIntelligenceTesting/jazzer) each week and whenever a parser changes.
- **OpenSSF Best Practices.** The project meets the [passing criteria](https://www.bestpractices.dev/projects/18461) of the OpenSSF Best Practices Badge.
- **OpenSSF Scorecard.** The repository's security practices (pinned dependencies, token permissions, signed releases and more) are scored every week; the badge here links to the full report.
- **Same key every time.** The signing certificate fingerprint is listed under [Getting started](#getting-started).

Found a security problem? Please report it privately as described in [SECURITY.md](SECURITY.md).

## Privacy

Audwyn has no internet permission at all. `BLUETOOTH_SCAN` is optional, used only on Android 12 and newer and only asked of people with AirPods or Beats, whose battery is broadcast over Bluetooth LE, and only where their controls don't connect; it is declared as never used for location, and Audwyn has no location permission. The microphone is only used by the microphone test, and the recording never leaves memory. Listening time is off unless you turn it on; it keeps only minutes per app and headset, on the phone, and can be deleted at any time. The preset database ships inside the app, settings stay on the phone and are excluded from cloud backups, and there are no ads, accounts or analytics.

<details>
<summary>Technical details</summary>

- Kotlin and Jetpack Compose, Android 9+ (API 28), targets API 36.
- The EQ runs on Android's DynamicsProcessing effect: a 40-band equalizer per ear, sampled from the parametric curve, followed by an optional one-band compressor (night mode) and a limiter that catches peaks. It attaches to the audio sessions that players announce; global mode also attaches to the output mix.
- Sony headsets use the MDR protocol (V1 and V2) over RFCOMM, as documented by [SonyHeadphonesClient](https://github.com/mos9527/SonyHeadphonesClient). Galaxy Buds use the SPP protocol documented by [Galaxy Buds Client](https://github.com/timschneeb/GalaxyBudsClient), Soundcore headsets the one documented by [OpenSCQ30](https://github.com/Oppzippy/OpenSCQ30). AirPods follow the protocol notes of [LibrePods](https://github.com/librepods-org/librepods). Other brands follow those of Gadgetbridge, OpenFreebuds, MiuixMoondrop and [JBL Protocol4](https://github.com/NeoHBz/JBLProtocol4). The length of every frame is checked, and its checksum where it has one, before anything is read from it, and every protocol is fuzz tested.
- RFCOMM is tried first; brands whose control protocol lives on Bluetooth LE (JBL, some Moondrop models) are reached over GATT. The LE link only sends anything once it has found the matching service, and only reads, a heartbeat and noise-control writes are ever built.
- AirPods are controlled over a classic Bluetooth L2CAP channel. Android has sockets for it but no public way to ask for one, so Audwyn creates the `BluetoothSocket` through a private constructor. It does that only for AirPods and Beats, only on phones known to complete the connection or when asked to try, and falls back to the broadcast battery when it is refused. Messages with serial numbers or the names of other devices are never written to the headset report.
- The AutoEq data is converted at build time by `tools/autoeq_import.py` into a compact binary file; the app parses it with strict bounds checks.
- The only components other apps can reach are the launcher activity, the widget, the Quick Settings tiles (system-only), a receiver for system Bluetooth broadcasts, and the standard audio-session broadcasts, whose values are validated.

</details>

## License

GPL-3.0-or-later. AutoEq presets are MIT licensed.

Audwyn is an independent project and is not affiliated with, endorsed by or sponsored by any headphone maker. Product and brand names are used only to say which devices work with the app and belong to their owners. Headset control protocols were implemented from public interoperability documentation; no vendor code or firmware is included.

© 2026 Mainstein
