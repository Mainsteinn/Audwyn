# Security policy

## Supported versions

Only the [latest release](https://github.com/Mainsteinn/Tunelace/releases/latest) gets security fixes. Please update before reporting.

## Reporting a vulnerability

Please report security problems privately through [GitHub's private vulnerability reporting](https://github.com/Mainsteinn/Tunelace/security/advisories/new), not in a public issue.

Include the app version, your Android version, the headset model if it matters, and the steps that show the problem. You should get a first answer within a week. Once a fix is released, the advisory is published with credit to you, unless you'd rather stay anonymous.

## Scope

Tunelace has no internet permission and no server, so reports are most useful about:

- malformed Bluetooth frames from a headset that crash the app or are read out of bounds,
- other apps reaching Tunelace's exported components (widget, tiles, broadcast receivers),
- imported files (EQ text, settings backups) that are not checked properly,
- the release APK not matching this source or the signing key below.

Release APKs are signed with a key whose SHA-256 certificate fingerprint is
`c6:98:b1:68:ff:94:be:b9:1e:e8:92:cf:15:96:f0:fd:34:a7:47:52:98:87:b0:ea:76:34:cc:2b:15:8e:8a:7f`.
