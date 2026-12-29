# AvanAva

**Speak Persian. Speak English. Get clean text, instantly.**

AvanAva is an on-device Persian (Farsi) and English speech-to-text app for
Android. Dictate in the app, or tap the floating button and watch your words
type themselves live into Telegram, WhatsApp, or any other text field.
Your voice never leaves your phone — there is no server, no account, and
no internet connection needed for recognition.

🖼️ [Poster](https://drive.google.com/file/d/1L5Z7WXYTBdC_YiGl067PT-atwcFOvvbX/view?usp=drivesdk)

## Download

**[Download AvanAva v1.5 APK](https://drive.google.com/file/d/1r5zCSV_G1oshtgOfrgB-cNCxRHUUiJHe/view?usp=drivesdk)** (~71 MB)

- Android 8.0+ (API 26), **arm64-v8a** devices only (most modern phones)
- The APK is signed with a debug key and is not on the Play Store, so
  Android will ask you to allow installing from your browser/files app —
  that warning is expected for sideloaded apps
- On first launch, grant the microphone permission. For the floating
  button you will also be asked for:
  - **Display over other apps** — so the floating button and recording
    pill can appear above other apps
  - **Accessibility service** — used narrowly and only to find the
    focused text field and insert/undo your dictated text. It does not
    read, log, or send your screen content anywhere; everything stays
    on-device

## Features

- **On-device Persian + English recognition** — both models are bundled
  in the APK; one model is loaded in RAM at a time
- **Floating button** — a small Dot A button that floats over any app:
  tap to start dictating, tap to stop; drag it to the ✕ to hide it
- **Live committed typing** — finalized words appear in the focused text
  field as you speak (~1–2 s behind your voice), while the still-forming
  partial text shows in the recording pill; long-press the floating
  button to switch between فارسی and English
- **Insert + Undo** — dictation is inserted at the cursor without
  touching your existing text, with an Undo capsule to remove the whole
  session; if insertion is not possible, you get a preview and the text
  is auto-copied to the clipboard ("Copied")
- **English / فارسی app language** — full UI translation with RTL layout
  in Persian, independent of the dictation language
- **Calm Dark design** — soft near-black, one blue accent, minimal
  capsules, transcript-first home screen
- **Long-text safeguards** — background recognition, session segmentation
  at pauses, chunked verified insertion, tail-only previews, and capped
  history, so long dictations do not hang the app
- **Privacy** — recognition runs entirely on the device; your audio and
  transcripts are never uploaded

Package `com.avan.tinyasrfa`, version 1.5, minSdk 26, targetSdk 34,
arm64-v8a only. Punctuation and capitalization come from the model itself.

## Building from source

The app is plain Java (no AndroidX, no Gradle) plus a small JNI bridge to
the [tinyasr](https://github.com/dkaraush/tinyasr) Rust library, compiled
as a static library for `aarch64-linux-android`.

This repository contains the app source. The large binary assets are
**not** committed; fetch them before building:

- **Models** (`app/src/main/assets/`): `fa.tzf.gz` (Persian) and
  `en.tzf.gz` (English, upstream `en-ru-uk.tzf.gz`) from
  [tinyasr](https://github.com/dkaraush/tinyasr) /
  [HuggingFace TelegramMessenger/TinyASR](https://huggingface.co/TelegramMessenger/TinyASR),
  plus `silero_vad.onnx.gz` (Silero VAD) from the tinyasr repository
- **Fonts** (`app/src/main/assets/`): Vazirmatn Regular/Bold (`.ttf`)
- **Launcher icons** (`app/src/main/res/mipmap-*/ic_launcher.png`)

You also need JDK 17, Android SDK platform 34 + build-tools 34, NDK r26d,
Rust stable with the `aarch64-linux-android` target, and a checkout of
tinyasr next to this project (see the paths at the top of `build.sh`).
Then:

```bash
bash build.sh
```

`build.sh` runs: cargo build (staticlib) → NDK clang JNI `.so` →
aapt2 compile/link → javac → d8 → zipalign → apksigner (debug key).

Host-side stress tests for the long-text logic live in `tests/`
(`TextLogicTest.java`, `StartupOrderCheck.py`).

## Credits

- Built on **[tinyasr](https://github.com/dkaraush/tinyasr)** by dkaraush
  (GPLv3) — the on-device ASR engine and models
- Silero VAD (MIT) for voice activity detection
- Model training data attribution: see the tinyasr README
  (YODAS v3, CC BY 3.0)
- Vazirmatn font for Persian UI text

## Author

**Avan Samani** — PhD in TEFL. I teach machines to listen in Persian and
students to think in two languages. Both are harder than they look.

- Email: avann.elt@gmail.com
- Instagram: [@avands](https://instagram.com/avands)
- Telegram: [@avanelt](https://t.me/avanelt)

## License

GPL-3.0-or-later, same as tinyasr. See [LICENSE](LICENSE).
