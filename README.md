# Retype

A keyboard for Android and iPhone with normal typing (suggestions, auto-correct, swipe, emoji) plus two buttons that use your own Gemini key:

- **AI** rewrites what you typed as Corrected, Official, Formal, Casual or Short.
- **Microphone** listens to you speak in Telugu, Kannada or Hindi and writes the message in the language you name at the end, in the same styles.

## Download

GitHub builds both apps after every push to `main` and puts them on the [Releases page](https://github.com/Shreyas0605/TypeAssist/releases/latest):

- [Retype.apk](https://github.com/Shreyas0605/TypeAssist/releases/latest/download/Retype.apk) for Android
- [Retype.ipa](https://github.com/Shreyas0605/TypeAssist/releases/latest/download/Retype.ipa) for iPhone, to install with Sideloadly or AltStore

## Android

Install `Retype.apk`, open Retype and follow the steps on the **Set up** tab. Needs Android 8 or newer.

To build it yourself, open the `android` folder in Android Studio and press Run. The app uses no third-party libraries.

## iPhone

Apple only allows iPhone apps to be built on a Mac. Needs iOS 16 or newer and Xcode 16 or newer.

**With a Mac**

1. Open `ios/Config.xcconfig` and change `APP_ID` to something of your own, for example `com.yourname.retype`.
2. Open `ios/Retype.xcodeproj`. For both targets, choose your team under Signing & Capabilities. A free Apple ID works; the app then needs re-installing every 7 days.
3. Connect your iPhone and press Run.
4. Open Retype on the phone, tap **Turn on Retype**, then Keyboards, and switch on Retype and **Allow Full Access**.

**Without a Mac**

Download `Retype.ipa` from the Releases page and install it with a sideloading tool such as AltStore or Sideloadly. This route is untested: those tools re-sign the app, which may stop the keyboard from seeing the key you save in the app. The Mac route does not have that risk.

## Gemini key

Get a key at https://aistudio.google.com/apikey, paste it on the **AI** tab and tap **Save and test**. Retype asks Google which models the key can use, sends each one a short real rewrite, and picks the newest of the fast ones. If that model later runs out of quota or is retired, the next working one is used automatically. No model names are written into the code.

- Android encrypts the key with the phone's Keystore. iPhone keeps it in the Keychain.
- Text goes to Google only when you tap the AI button, and a recording only when you tap Done. Android password fields show neither button, and iPhone uses its own keyboard for passwords.

## Speaking a message

1. Tap the microphone and talk normally: slang, regional accent and mixed English are fine. Pauses never stop it. It listens until you tap **Done**, for up to 30 minutes on Android and 15 on iPhone.
2. At the end, say the language to write in, in any wording: "in English", "Telugu lo rayi", "Kannada dalli bari", "Hindi mein likho". If you say none, it writes in the language you spoke.
3. Pick a style and tap a version to add it to your text. The language buttons rewrite the same message in another language without speaking again. "Heard" shows what Gemini understood.

If the keyboard closes or a call comes in, the recording is paused and kept. If Gemini cannot be reached, the recording is kept until you try again. It is deleted as soon as the message has been written or you cancel.

**On iPhone** Apple does not let any third-party keyboard use the microphone. Tapping it opens the Retype app, which starts recording. Go back to the app you were writing in and keep talking; the keyboard shows the recording and the Done button. If the Retype app does not open by itself, open it from the Home Screen. Apple has no official way for a keyboard to open its app, so check the App Store rules before publishing this part.

## How the predictions work

There are no hand-written predictions. `en.lm` is a 4-gram language model trained on about 10 million words of real conversations, text messages and articles, blended with web-scale word statistics. On top of that the keyboard learns your own words and phrases on the phone. A word counts as yours after you type it twice, or as soon as you tap it in the suggestion bar.

Long-press a suggestion to stop seeing it. **Forget learned words** on the Typing tab clears everything.

See `model/README.md` for accuracy, sources and how to retrain.

## Where things are

| Part | Android | iPhone |
|---|---|---|
| Prediction, auto-correct, swipe | `core/Predictor.kt`, `LanguageModel.kt`, `SwipeDecoder.kt` | `Shared/` (same names) |
| Learned words | `core/UserHistory.kt` | `Shared/UserHistory.swift` |
| Gemini: models and rewriting | `core/Gemini.kt` | `Shared/Gemini.swift` |
| Keyboard behaviour | `ime/RetypeService.kt` | `RetypeKeyboard/KeyboardViewController.swift` |
| Keys and touch | `ime/KeyboardView.kt`, `Layouts.kt` | `RetypeKeyboard/KeysView.swift`, `KeyLayouts.swift` |
| AI panel | `ime/AiPanel.kt` | `RetypeKeyboard/AiPanelView.swift` |
| Recording | `ime/VoiceRecorder.kt`, `VoicePanel.kt` | `Retype/VoiceRecorder.swift`, `Shared/VoiceLink.swift`, `RetypeKeyboard/VoicePanelView.swift` |
| Settings app | `app/MainActivity.kt` | `Retype/` |

The two engines give identical results. If you change a constant in one `Predictor`, change it in the other.

To add or reword a tone, edit the `Tone` list at the top of `Gemini.kt` and `Gemini.swift`.

## Known limits

- English layout only. Kannada or Hindi typed in English letters works and is learned as you type.
- Speaking needs the internet, and long recordings take longer to write.
- iPhone shows a keyboard only part of a long text. For a message of several paragraphs, select the text first, then tap the AI button.

## Before publishing

- Android: raise `targetSdk` in `android/app/build.gradle.kts` to what Google Play currently requires, test, and sign with your own private key. `debug.keystore` is public and only for testing.
- iPhone: a paid Apple Developer account is needed.
- Read the data licences in `model/README.md`.
