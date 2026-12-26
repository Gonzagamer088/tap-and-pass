# Contributing

Bug reports, translations and pull requests are welcome. For a large change, open an issue first so
we can agree on it before you spend time. For questions and ideas, join us on
[Discord](https://discord.gg/YpknFdmeQA).

## Set up
You need JDK 21 and the Android 36 SDK; Android Studio brings both. Fork the repository, clone your
fork and open the folder in Android Studio, or build from a terminal:

    ./gradlew :app:assembleDebug

## Send a pull request
1. Create a branch from `main` in your fork.
2. Keep each pull request to one change, and add or update tests when behavior changes.
3. Run what the CI runs:

       ./gradlew :core:test :app:testDebugUnitTest :app:assembleDebug :app:assembleRelease :app:lintDebug

4. Open the pull request against `main` and fill in the template.

The **Mergeable** check must be green, and the branch up to date with `main`, before merging. The
first time you contribute, a maintainer may have to approve the CI run. When it finishes, its page has
the APK of your change under Artifacts. To install it over another build, uninstall that one first:
each build is signed with a different debug key.

## Where things are
- `core/`: the protocol in plain Kotlin, with no Android dependencies. Tests run in seconds.
- `app/`: NFC, Bluetooth, Wi-Fi Direct, storage and screens.

Both phones must speak the same protocol. If a change to `core/` breaks compatibility with the
released version, say so in the pull request.

## Test on real phones
NFC, Bluetooth and Wi-Fi Direct can't be simulated. If you touch them, go through this list with two
phones and note their models. Phone A has the app open:

- B on its home screen: the card pops up and connects
- B inside another app: the card appears on top and, once closed, that app is still there
- B with other NFC apps installed: Android doesn't ask which one to open
- B with the app already open: connects only once
- B locked: nothing opens
- Repeat swapping A and B
- Photo and video with Wi-Fi on (should say "Wi-Fi Direct")
- With Wi-Fi off, and with "Bluetooth only": goes over Bluetooth
- When finished, both disconnect and don't join again by themselves
- Tap the notification during a transfer: opens the card
- Share from the gallery, keep going in background, and everything arrives
- Choose another folder in Settings, and a different one for a single file: each lands where it should
- Share a link from the browser: the other phone can open and copy it, and nothing is saved
- Decline; cancel from each side; walk away halfway
- Turn the screen off during a transfer

## Translations
Texts live in `app/src/main/res/values*/strings.xml`. Every language must have every text. Corrections
from native speakers are especially useful: [TRANSLATING.md](TRANSLATING.md) explains how to send them,
even without programming.

## License
Contributions are published under the [GNU General Public License v3.0](LICENSE).
