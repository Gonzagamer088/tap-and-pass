<div align="center">

# Tap and Pass

**Send files between two Android phones by holding them together.**

No accounts, no pairing, no internet.

[![Download APK](https://img.shields.io/badge/Download_APK-1B2A6B?style=for-the-badge&logo=android&logoColor=D9F24B)](https://github.com/Gonzagamer088/tap-and-pass/releases/latest/download/tap-and-pass.apk)
[![Join our Discord](https://img.shields.io/badge/Join_our_Discord-5865F2?style=for-the-badge&logo=discord&logoColor=white)](https://discord.gg/YpknFdmeQA)

[<img src="docs/obtainium.png" height="48" alt="Get it on Obtainium">](https://apps.obtainium.imranr.dev/redirect?r=obtainium://app/%7B%22id%22%3A%22io.github.gonzagamer088.tapandpass%22%2C%22url%22%3A%22https%3A%2F%2Fgithub.com%2FGonzagamer088%2Ftap-and-pass%22%2C%22author%22%3A%22Gonzagamer088%22%2C%22name%22%3A%22Tap%20and%20Pass%22%7D)
[<img src="docs/uptodown.png" height="48" alt="Get it on Uptodown">](https://tap-and-pass.en.uptodown.com/android)
[<img src="https://api.producthunt.com/widgets/embed-image/v1/featured.svg?post_id=1383670&theme=light&t=1798284700441" height="48" alt="Tap and Pass on Product Hunt">](https://www.producthunt.com/products/tap-and-pass?embed=true&utm_source=badge-featured&utm_medium=badge&utm_campaign=badge-tap-and-pass)

[![Latest release](https://img.shields.io/github/v/release/Gonzagamer088/tap-and-pass)](https://github.com/Gonzagamer088/tap-and-pass/releases/latest)
[![PR checks](https://github.com/Gonzagamer088/tap-and-pass/actions/workflows/pr.yml/badge.svg?branch=main)](https://github.com/Gonzagamer088/tap-and-pass/actions/workflows/pr.yml)
[![License: GPL v3](https://img.shields.io/github/license/Gonzagamer088/tap-and-pass)](LICENSE)
[![Crowdin](https://badges.crowdin.net/tap-and-pass/localized.svg)](https://crowdin.com/project/tap-and-pass)

<img src="docs/demo.gif" width="720" alt="Animation: two phones touch, the app opens by itself on the second one, its owner accepts and the file is transferred">

</div>

## Why use it
- **One touch.** Only one person needs to have the app open: a card pops up on the other phone, on top
  of whatever it was showing.
- **Private.** Files go straight from one phone to the other, encrypted, and nothing is saved until the
  receiver accepts.
- **Works offline.** It uses Wi-Fi Direct, or Bluetooth when Wi-Fi Direct isn't available (for example,
  with Wi-Fi turned off).
- **Leaves nothing running.** The connection ends by itself once everything has been sent.
- **In 13 languages**, free and open source.

## Screenshots
<p align="center">
  <img src="docs/home.png" width="23%" alt="Home screen with a video ready to send">
  <img src="docs/incoming.png" width="23%" alt="Card on the other phone asking to accept or decline the file">
  <img src="docs/sending.png" width="23%" alt="Transfer in progress over Wi-Fi Direct">
  <img src="docs/received.png" width="23%" alt="Card saying the file has been received">
</p>

## Install
You need two phones with Android 10 or later and NFC. On both of them:

1. [Download the APK](https://github.com/Gonzagamer088/tap-and-pass/releases/latest/download/tap-and-pass.apk),
   open it and allow installing apps from unknown sources.
2. Open the app once: it asks for your name, where to save files and the permissions it needs.

Once one phone has it, tap "The other phone doesn't have the app?" and scan the code with the other one.

To get new versions automatically, add it to [Obtainium](https://github.com/ImranR98/Obtainium) with the
button above.

## Use
1. Open the app and choose the files. You can also share them to Tap and Pass from the gallery or any
   other app, and links and texts too: the other phone can open or copy them.
2. Hold the phones back to back. The other one must have NFC on and its screen on and unlocked.
3. Tap Accept on the other phone. Once they are connected you can move them apart a little.

If the first touch doesn't connect, move the phones: the NFC antenna's position varies by model.

## How it works
1. The phone showing the app emulates an NFC tag holding an identifier, a public key and a
   single-use secret. With the app closed it doesn't act as a tag, so it doesn't clash with other apps.
2. The other phone's system reads it and shows the app's card. The message names this app (AAR), so
   Android doesn't ask which app to use even if others support NFC.
3. That phone finds the first one over Bluetooth LE and opens an L2CAP channel, without pairing.
4. Everything is encrypted (ECDH P-256 + AES-256-GCM). Both phones show the same 4-digit code.
5. Nothing is saved until the receiver taps Accept. Files go to `Download/TapAndPass`,
   or to the folder you choose in Settings, where you can also ask to pick one for each file.

`core/` holds the protocol in plain Kotlin; `app/` holds the Android part.

## Languages
English (default), Spanish, Portuguese, French, German, Italian, Russian, Arabic, Hindi, Simplified
Chinese, Japanese, Korean and Czech. The app follows the phone's language; on Android 13 or later it can be
changed just for this app in Settings. Most translations haven't been reviewed by a native speaker yet: to
correct one or add a language, see [TRANSLATING.md](TRANSLATING.md).

## Build
Open the folder in Android Studio, or use JDK 21 and the Android 36 SDK:

    ./gradlew :app:assembleDebug

The APK is written to `app/build/outputs/apk/debug/`. It is signed with a debug key, so uninstall the
released app before installing it.

## Contributing
We are looking for contributors. Bug reports, translations and pull requests are welcome: see
[CONTRIBUTING.md](CONTRIBUTING.md), and ask anything on [Discord](https://discord.gg/YpknFdmeQA). If it
doesn't work on your phones, [open an issue](https://github.com/Gonzagamer088/tap-and-pass/issues/new/choose)
with their models and the report from Settings.

## License
[GNU General Public License v3.0](LICENSE)
