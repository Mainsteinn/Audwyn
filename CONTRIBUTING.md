# Contributing

Thanks for helping Audwyn. Bug reports, headset reports and pull requests are all welcome.

## Reporting problems

- **Bugs and ideas:** open an [issue](https://github.com/Mainsteinn/Audwyn/issues). Include the app version, your Android version, the headset model and the steps that show the problem.
- **Missing battery, noise control or in-ear detection for your headset:** use the **Headset report** issue template; it explains how to capture what the headset sends.
- **Security problems:** please don't open a public issue. Follow [SECURITY.md](SECURITY.md).
- **Questions:** use [Discussions](https://github.com/Mainsteinn/Audwyn/discussions).

## Pull requests

1. Fork the repository and create a branch from `main`.
2. Build and test with JDK 21: `./gradlew :app:testDebugUnitTest :app:lintRelease`. Both must pass with no lint errors.
3. **Tests are required.** Every new feature or bug fix comes with unit tests in `app/src/test/` that fail without the change. A new headset protocol, or a change to one, also needs a recorded-frame test and an entry in the fuzz targets (`FuzzTargets.kt`).
4. If the screens change, refresh the screenshots with `./gradlew :app:recordRoborazziDebug --tests '*ScreenshotTest*'`, and let `./gradlew :app:testDebugUnitTest --tests '*MonkeyTest' -Pmonkey=1` tap around at random for two minutes. Another number is another way through the app.
5. Keep the style of the surrounding code: Kotlin, Jetpack Compose, no new permissions and no network access. New dependencies must be free software.
6. Describe what changed and why in the pull request. Commits on `main` must be signed.

Every pull request runs the build, the unit tests and Android lint, and a maintainer reviews it before it is merged. The fuzzer runs on `main` after any protocol change and every week.

## Code of conduct

Be kind and constructive. Harassment or personal attacks are not accepted in issues, discussions or pull requests.

## License

By contributing you agree that your contribution is licensed under GPL-3.0-or-later, the license of this project.
