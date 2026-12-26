# AGENTS.md

Tap and Pass is an Android app that sends files, links and texts between two phones by holding them
together. NFC introduces the phones, Bluetooth LE connects them, and the data travels encrypted over
Wi-Fi Direct, or over Bluetooth when Wi-Fi Direct isn't available.

[README.md](README.md) explains how to use it and [CONTRIBUTING.md](CONTRIBUTING.md) how to contribute.

## Commands
You need JDK 21 and the Android 36 SDK. On Windows, use `gradlew.bat`.

    ./gradlew :core:test                    # protocol, takes seconds
    ./gradlew :app:testDebugUnitTest        # app and screens, takes minutes
    ./gradlew :app:testDebugUnitTest --tests '*ControllerTest*'
    ./gradlew :app:assembleDebug

Before opening a pull request, run what the CI runs:

    ./gradlew :core:test :app:testDebugUnitTest :app:assembleDebug :app:assembleRelease :app:lintDebug

The app tests draw the screens to `app/build/screenshots` and `app/build/languages`. Look at them after
changing the UI or a text.

## Layout
- `core/`: the protocol in plain Kotlin. No Android dependencies.
  - `Handshake`, `Crypto`, `SecureChannel`: key agreement and encryption
  - `Wire`: messages. `PeerSession`: the conversation and the transfers
  - `NdefTag`: what the other phone reads over NFC
- `app/`: everything that needs Android, in `com.tapandpass`.
  - `TransferController`: joins NFC, Bluetooth and the session, and owns `AppState`
  - `MainActivity` is the full app; `PopupActivity` is the card shown on touch or on Share
  - `transport/`, `storage/`, `nfc/`, `ui/`

## Rules that are easy to break
- **State:** `TransferController` settles connections and transfers on its single thread (`exec`). Use it
  when a change depends on them, and never block the UI.
- **Compatibility:** released versions must still talk to each other. Say so in the pull request if a
  change to `core/` breaks that.
- **Trust nothing the other phone sends.** Clean names with `FileNames.sanitize`, work out the type from
  the extension, and check sizes, order and acceptance in `PeerSession`.
- **Nothing is written before the person accepts,** and an unfinished file is deleted.
- **NFC:** `PopupActivity` must be the only activity with the `NDEF_DISCOVERED` filter, and the standard
  NDEF identifier is registered only while the app is visible. Otherwise Android asks which app to open.
- **Privacy:** no accounts, analytics or servers. `INTERNET` is only for the sockets between the phones.
  Reports never include names or files.
- Don't change `applicationId` or remove `vcsInfo.include = false`, which keeps the build reproducible.

## Texts
Every text lives in `app/src/main/res/values*/strings.xml` and must be in all 12 languages. Use `’`
instead of a straight apostrophe, and keep placeholders such as `%1$s`. Check Arabic too: it is written
from right to left.

## Style
- Follow the file you are editing: compact Kotlin, small functions, early returns.
- Comment only what the code can't say, usually why. Everything in the repository is in English, except
  the translations.
- Avoid new dependencies.
- Test names are sentences: `` `rejecting writes nothing and allows another offer` ``.

## Pull requests
- Work on a branch and open a pull request against `main`. One change each, with tests when behavior
  changes. The **Mergeable** check must be green.
- Commit subjects are short and start with a verb: "Add an Obtainium button to the README".
- Tests can't simulate the radios. Changes to NFC, Bluetooth or Wi-Fi Direct need the list in
  CONTRIBUTING.md on two real phones. Never say it was tested on phones if it wasn't.
- Never commit signing keys, passwords, `local.properties` or `dist/`. Releases are signed and published
  only by the maintainer.
