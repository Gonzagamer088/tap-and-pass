# Translating

Tap and Pass is in 13 languages, and native speakers haven't reviewed most of them yet. If you speak
one of them, even a small correction helps. You don't need to know how to program or install anything.

## Translate on Crowdin
It's the easiest way: you see each English text next to its translation, and don't touch any file.

1. Open [Tap and Pass on Crowdin](https://crowdin.com/project/tap-and-pass), create a free account and choose your language.
2. Correct a text or suggest a better one. If there are already several, vote for the one you prefer.

Crowdin sends the changes here by itself. If your language isn't in the list, ask for it on
[Discord](https://discord.gg/YpknFdmeQA) or in
[an issue](https://github.com/Gonzagamer088/tap-and-pass/issues/new/choose).

Read [what to keep as it is](#what-to-keep-as-it-is) and [how it should sound](#how-it-should-sound) first.

## Or fix it on GitHub
1. Open the file of your language, for example
   [Spanish](app/src/main/res/values-es/strings.xml), and press the pencil. GitHub makes a copy of the
   project for you.
2. Change only the text between `>` and `<`:

       <string name="accept">Aceptar</string>

3. Press **Commit changes** and then **Propose changes** and **Create pull request**. Say which phrases
   sounded wrong and why, if you can.

| Language | File | Language | File |
|---|---|---|---|
| Arabic | [values-ar](app/src/main/res/values-ar/strings.xml) | Japanese | [values-ja](app/src/main/res/values-ja/strings.xml) |
| Chinese (Simplified) | [values-zh](app/src/main/res/values-zh/strings.xml) | Korean | [values-ko](app/src/main/res/values-ko/strings.xml) |
| French | [values-fr](app/src/main/res/values-fr/strings.xml) | Portuguese | [values-pt](app/src/main/res/values-pt/strings.xml) |
| German | [values-de](app/src/main/res/values-de/strings.xml) | Russian | [values-ru](app/src/main/res/values-ru/strings.xml) |
| Hindi | [values-hi](app/src/main/res/values-hi/strings.xml) | Spanish | [values-es](app/src/main/res/values-es/strings.xml) |
| Italian | [values-it](app/src/main/res/values-it/strings.xml) | Czech | [values-cs](app/src/main/res/values-cs/strings.xml) |
| English (original) | [values](app/src/main/res/values/strings.xml) | | |

Would you rather not use either? Send the correction on [Discord](https://discord.gg/YpknFdmeQA).

## Add a language on GitHub
1. Copy [values/strings.xml](app/src/main/res/values/strings.xml) to
   `app/src/main/res/values-<code>/strings.xml`, with the
   [two-letter code](https://en.wikipedia.org/wiki/List_of_ISO_639_language_codes) of your language:
   `values-pl` for Polish.
2. Translate every text. The build fails if one is missing.
3. Add the language to the lists at the end of
   [LanguagesTest.kt](app/src/test/kotlin/com/tapandpass/LanguagesTest.kt) and
   [PagesTest.kt](app/src/test/kotlin/com/tapandpass/PagesTest.kt), and to the README. If you don't know
   how, say so in the pull request and we'll do it.

## What to keep as it is
- **The `name`** of each text: `name="accept"`. The app looks for it. Crowdin takes care of this one.
- **Placeholders.** The app replaces them with a name or a number. Move them wherever your language needs
  them, but don't change them:

  | In the text | On the phone |
  |---|---|
  | `%1$s wants to send you files` | Ana's phone wants to send you files |
  | `Step %1$d of %2$d` | Step 2 of 4 |

- **Names:** Tap and Pass, Wi-Fi Direct, Bluetooth, NFC, QR. Follow what Android does in your language.

## Plurals
Languages have different plural forms, so your file may need more or fewer lines than the English one:

    <plurals name="send_files">
        <item quantity="one">Отправить %d файл</item>
        <item quantity="few">Отправить %d файла</item>
        <item quantity="many">Отправить %d файлов</item>
        <item quantity="other">Отправить %d файла</item>
    </plurals>

`other` is always required. Look up which ones your language uses in the
[Unicode table](https://www.unicode.org/cldr/charts/latest/supplemental/language_plural_rules.html).

## How it should sound
- Plain and friendly, as you would say it to someone next to you. Meaning matters more than a literal
  translation.
- Address the person in the same way throughout the file.
- Use the words Android uses in your language for Settings, Downloads or Share.
- Keep buttons short: they should fit on one line of a small phone.
- Write `’` instead of `'`. On GitHub, also `&amp;` instead of `&`: the plain ones break the file.

## See it on your phone
Every pull request is built automatically. When the checks finish, open **Details** next to one of them,
then **Summary**, and download `tap-and-pass-debug-apk` under Artifacts. You need to be signed in to
GitHub. It has a different signature, so uninstall the app before installing it.

The app follows the phone's language. On Android 13 or later you can change it just for this app in
Settings → Apps → Tap and Pass → Language.
