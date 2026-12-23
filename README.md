# Android download manager (early test)

An experiment towards an open-source download manager for Android, based on
[Prism Download Manager](https://github.com/FortoGraphy/prism-download-manager) by Jan Sechovec
and contributors. This is a separate project, not an official Prism app.

Right now it is a plain test app. It downloads one link at a time with Prism's download engine, using
up to 8 connections, and:

- keeps going while you use other apps or the screen is off, with a progress notification
- can pause and resume, and keeps its progress if the app is closed
- uses Wi-Fi only
- saves the finished file to your Downloads folder

## Try it

You need a 64-bit ARM phone (most phones) with Android 14 or newer.

1. Sign in to GitHub, open **Actions**, and pick the latest successful **Build and test** run.
2. Download `engine-test.apk` and open it on your phone.

Uninstall the old test app before installing a newer one.

## How it is built

GitHub Actions builds everything and tries real downloads on an Android 16 emulator; see
`.github/workflows/android.yml`. `rust/` connects Prism's engine to Android with
[UniFFI](https://mozilla.github.io/uniffi-rs/), and `app/` is the Android app.

## License

[MIT](LICENSE). Prism is also MIT licensed; its notice is in
[licenses/Prism-LICENSE.txt](licenses/Prism-LICENSE.txt).
