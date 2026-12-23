# Android download manager (early test)

An experiment towards an open-source download manager for Android, based on
[Prism Download Manager](https://github.com/FortoGraphy/prism-download-manager) by Jan Sechovec
and contributors. This is a separate project, not an official Prism app.

Right now it is only a test app. It answers one question: does Prism's download engine work on
Android? It downloads one 99 MB file over HTTPS with up to 8 connections, can pause and resume,
and checks that the file arrived intact.

## Try it

You need a 64-bit ARM phone (most phones) with Android 8 or newer.

1. Sign in to GitHub, open **Actions**, and pick the latest successful **Build test app** run.
2. Download `engine-test.apk` and open it on your phone.
3. Use Wi-Fi: the test downloads 99 MB.

Uninstall the old test app before installing a newer one.

## How it is built

GitHub Actions builds everything; see `.github/workflows/android.yml`. `rust/` connects Prism's
engine to Android, and `app/` is the screen.

## License

[MIT](LICENSE). Prism is also MIT licensed; its notice is in
[licenses/Prism-LICENSE.txt](licenses/Prism-LICENSE.txt).
