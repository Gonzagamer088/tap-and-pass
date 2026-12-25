# Tap and Pass

Android app to send files between two phones by holding them together. NFC connects
them and files travel over Wi-Fi Direct, or over Bluetooth when Wi-Fi Direct isn't available (for
example, with Wi-Fi turned off). The connection ends by itself once everything has been sent.

Only **one** person needs to have the app open: when the phones touch, a card pops up on the other
one, on top of whatever it was showing.

## Requirements
- Android 10 or later, with NFC, on both phones.
- The app installed on both and opened once to grant permissions.
- The phone where the card pops up must have NFC on and its screen on and unlocked.

## Install
Download `tap-and-pass.apk` from this repository's Releases (or build it) on each phone, open it and
allow installing apps from unknown sources. It is a debug build, not suitable for Google Play.

## Build
Open the folder in Android Studio, or use JDK 21 and the Android 36 SDK:

    ./gradlew :app:assembleDebug
    ./gradlew :core:test :app:testDebugUnitTest :app:lintDebug

The APK is written to `app/build/outputs/apk/debug/`.

## How it works
1. The phone showing the app emulates an NFC tag holding an identifier, a public key and a
   single-use secret. With the app closed it doesn't act as a tag, so it doesn't clash with other apps.
2. The other phone's system reads it and shows the app's card. The message names this app (AAR), so
   Android doesn't ask which app to use even if others support NFC.
3. That phone finds the first one over Bluetooth LE and opens an L2CAP channel, without pairing.
4. Everything is encrypted (ECDH P-256 + AES-256-GCM). Both phones show the same 4-digit code.
5. Nothing is saved until the receiver taps Accept. Files go to `Download/TapAndPass`.

`core/` holds the protocol in plain Kotlin; `app/` holds the Android part.

## Languages
English (default), Spanish, Portuguese, French, German, Italian, Russian, Arabic, Hindi, Simplified
Chinese, Japanese and Korean. The app follows the phone's language; on Android 13 or later it can be
changed just for this app in Settings. To add one, copy `app/src/main/res/values/strings.xml` to
`values-<language>/` and translate it.

## Contributing
Pull requests are welcome: see [CONTRIBUTING.md](CONTRIBUTING.md). Each one is built, linted and tested
as merged into `main`, and can only be merged when the **Mergeable** check is green.

## Still to be tested on two phones
Real NFC, Bluetooth and Wi-Fi Direct can't be simulated. Phone A has the app open:

- [ ] B on its home screen: the card pops up and connects
- [ ] B inside another app: the card appears on top and, once closed, that app is still there
- [ ] B with other NFC apps installed: Android doesn't ask which one to open
- [ ] B with the app already open: connects only once
- [ ] B locked: nothing opens
- [ ] Repeat swapping A and B
- [ ] Photo and video with Wi-Fi on (should say "Wi-Fi Direct")
- [ ] With Wi-Fi off, and with "Bluetooth only": goes over Bluetooth
- [ ] When finished, both disconnect and don't join again by themselves
- [ ] Tap the notification during a transfer: opens the card
- [ ] Share from the gallery, keep going in background, and everything arrives
- [ ] Decline; cancel from each side; walk away halfway
- [ ] Turn the screen off during a transfer

If the first tap doesn't connect, move the phones: the NFC antenna's position varies by model.

## License
[GNU General Public License v3.0](LICENSE)
