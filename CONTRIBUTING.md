# Contributing

Bug reports, translations and pull requests are welcome. For a large change, open an issue first so
we can agree on it before you spend time.

## Set up
You need JDK 21 and the Android 36 SDK; Android Studio brings both. Fork the repository, clone your
fork and open the folder in Android Studio, or build from a terminal:

    ./gradlew :app:assembleDebug

## Send a pull request
1. Create a branch from `main` in your fork.
2. Keep each pull request to one change, and add or update tests when behavior changes.
3. Run what the CI runs:

       ./gradlew :core:test :app:testDebugUnitTest :app:assembleDebug :app:lintDebug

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
NFC, Bluetooth and Wi-Fi Direct can't be simulated. If you touch them, go through the list in the
[README](README.md#still-to-be-tested-on-two-phones) with two phones and note their models.

## Translations
Texts live in `app/src/main/res/values*/strings.xml`. Every language must have every text. Corrections
from native speakers are especially useful.

## License
Contributions are published under the [GNU General Public License v3.0](LICENSE).
