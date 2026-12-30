<p align="center">
  <a href="https://drive.google.com/file/d/1L5Z7WXYTBdC_YiGl067PT-atwcFOvvbX/view?usp=drivesdk">
    <img src="https://drive.google.com/thumbnail?id=1L5Z7WXYTBdC_YiGl067PT-atwcFOvvbX&sz=w1600" alt="AvanAva — Speak in Persian or English. Get clean text, instantly. By Avan Samani" width="100%">
  </a>
</p>

<h1 align="center">AvanAva</h1>

<p align="center"><strong>Speak Persian. Speak English. Get clean text, instantly.</strong></p>
<p align="center" dir="rtl"><strong>فارسی صحبت کنید. انگلیسی صحبت کنید. متن تمیز تحویل بگیرید، همان لحظه.</strong></p>

<p align="center">
  <img src="https://img.shields.io/badge/Android-8.0%2B-3DDC84?logo=android&logoColor=white" alt="Android 8.0+">
  <img src="https://img.shields.io/badge/version-1.6%20universal-2E7CF6" alt="Version 1.6 universal">
  <img src="https://img.shields.io/badge/recognition-100%25%20on--device-111113" alt="100% on-device">
  <img src="https://img.shields.io/badge/license-GPLv3-blue" alt="GPLv3">
</p>

AvanAva is an **on-device Persian (Farsi) and English speech-to-text app
for Android**. Dictate inside the app, or tap the floating Dot A button
over any app and watch your words type themselves live into Telegram,
WhatsApp, or any other text field.

Your voice never leaves your phone. There is no server, no account, and
no internet connection needed for recognition — both language models are
bundled in the APK and run entirely on the device.

<p align="center">
  <a href="https://drive.google.com/file/d/1_L6yGF6M0J8mcRgEluJvtWdXwVdU_MZD/view?usp=drivesdk">
    <img src="https://img.shields.io/badge/⬇%20Download-AvanAva%20v1.6%20Universal%20APK%20(~77%20MB)-2E7CF6?style=for-the-badge" alt="Download AvanAva v1.6 Universal APK">
  </a>
</p>

## Screenshots

<sub>UI previews rendered from the v1.5 Calm Dark design.</sub>

| Home — Farsi | Recording | Settings |
|:---:|:---:|:---:|
| <img src="https://drive.google.com/thumbnail?id=1eKRLFTitnxtqHj6r4kUt81yRFPDI1BOu&sz=w600" width="240" alt="AvanAva home screen, Farsi / Persian selected"> | <img src="https://drive.google.com/thumbnail?id=1cZxL-SESqr4_5ARHN48D9BVTNQf5Q2Ig&sz=w600" width="240" alt="Recording a Persian transcription on-device"> | <img src="https://drive.google.com/thumbnail?id=1J4U6zeiZ0BLSsaccURWW1Vc9QIQekJeA&sz=w600" width="240" alt="Settings with Dot A logo, language, dictation and setup groups"> |
| Floating button + live typing | Persian UI (RTL) | |
| <img src="https://drive.google.com/thumbnail?id=1JGv5AWkSEV-I6DxUK9O3_C3FMn7adHVU&sz=w600" width="240" alt="Floating Dot A button and recording pill over a chat, words typing live"> | <img src="https://drive.google.com/thumbnail?id=1s8Prf3xHczBL9IkQZDNa_cwYLuTHX75K&sz=w600" width="240" alt="AvanAva home screen in Persian, right-to-left"> | |

## Features

- **On-device Persian + English recognition** — both models are bundled
  in the APK; one model is loaded in RAM at a time, so switching
  languages is safe and never happens mid-recording
- **Floating button** — a small Dot A button that floats over any app:
  tap to start dictating, tap to stop; drag it to the ✕ to hide it; it
  snaps to the screen edge and fades when idle. The status-bar icon is
  the Dot A itself
- **Live committed typing** — finalized words appear in the focused
  text field as you speak (~1–2 s behind your voice), while the
  still-forming partial text shows in the recording pill. If focus is
  lost or the field changes mid-dictation, live typing pauses safely
  and the text is copied at stop instead of typing into the wrong place
- **Insert + Undo** — dictation is inserted at the cursor without
  touching your existing text, with an Undo capsule to remove the whole
  session; Cancel removes live-typed text. If insertion is not
  possible, you get a preview and the text is auto-copied to the
  clipboard ("Copied")
- **FA / EN switching** — long-press the floating button to switch
  between فارسی and English; the pill shows the current language
- **English / فارسی app language** — full UI translation with RTL
  layout and Vazirmatn type in Persian, independent of the dictation
  language
- **Calm Dark design** — soft near-black (`#111113`), one blue accent
  (`#2E7CF6`), transcript-first home screen, minimal capsules
- **History, copy, share** — past transcriptions are kept on-device
  (capped) and can be reloaded, copied, or shared
- **Long-text safeguards** — background recognition, session
  segmentation at pauses, chunked verified insertion, tail-only
  previews, and capped history, so long dictations do not hang the app
- **Model punctuation** — punctuation and capitalization come from the
  model itself; the app never adds or strips them

## How it works

AvanAva is built on [tinyasr](https://github.com/dkaraush/tinyasr), a
compact on-device ASR engine (INT4 models, ~30–38 MiB per language)
with streaming recognition, a full-context second pass, and Silero
voice-activity detection. The Persian model and the English model
(upstream `en-ru-uk`) ship inside the APK; audio is processed locally
by the native engine through a small JNI bridge. Nothing is uploaded —
there is no network code path for recognition at all.

## Privacy

- Recognition runs **entirely on the device**; audio and transcripts
  are never uploaded, and no account is required
- The Accessibility service is used **narrowly**: only to find the
  focused editable text field and insert/undo your dictated text. It
  does not read, log, or send your screen content anywhere
- History is stored only on your phone and can be cleared in Settings

## Install

1. **[Download the v1.6 Universal APK](https://drive.google.com/file/d/1_L6yGF6M0J8mcRgEluJvtWdXwVdU_MZD/view?usp=drivesdk)**
   (~77 MB, Android 8.0+ / API 26, **universal** — arm64-v8a, armeabi-v7a, x86_64 and x86, so it installs on any Android phone CPU; most
   modern phones)
2. The APK is signed with a debug key and is not on the Play Store, so
   Android will ask you to allow installing from your browser/files
   app — that warning is expected for sideloaded apps. Google Play
   Protect may also warn about, or even block, the install; see
   [If Play Protect blocks the install](#if-play-protect-blocks-the-install)
   below
3. On first launch, grant the **microphone** permission
4. For the floating button, also allow:
   - **Display over other apps** — so the floating button and recording
     pill can appear above other apps
   - **Accessibility service** — so dictated words can type into the
     focused field (see Privacy above). If Android blocks enabling it
     with a "restricted settings" warning, go to
     *Settings → Apps → AvanAva → ⋮ → Allow restricted settings*, then
     enable AvanAva under Accessibility

Package `com.avan.tinyasrfa`, version 1.6, minSdk 26, targetSdk 34,
universal (arm64-v8a + armeabi-v7a + x86_64 + x86).

### If Play Protect blocks the install

This is expected, and it does not mean the app is harmful. AvanAva is
installed from outside the Play Store (sideloaded) and uses an
Accessibility service — only to type your dictated text into the
focused text field and undo that typing (see [Privacy](#privacy)).
Google treats Accessibility as sensitive access, so Play Protect
judges each new APK file strictly and may show a warning, or a hard
block such as *"App blocked to protect your device — this app
requested access to sensitive data"*, even though recognition is
fully on-device and the source code is open for anyone to inspect.

Depending on what you see:

1. **If the warning offers "More details" → "Install anyway"**, tap
   those and continue.
2. **If it only offers "Got it"** (no way to install anyway),
   temporarily turn Play Protect scanning off, install, then turn it
   straight back on:
   - Open the **Play Store** → tap your **profile picture** →
     **Play Protect** → **Settings** (gear icon)
   - Turn **off** *Scan apps with Play Protect*
   - Install the AvanAva APK
   - Go back and turn *Scan apps with Play Protect* **back on
     immediately** after installing
3. **If Android then blocks enabling Accessibility** with a
   "restricted settings" warning, go to
   *Settings → Apps → AvanAva → ⋮ → Allow restricted settings*, then
   enable AvanAva under Accessibility (step 4 above).

## Usage

- **In the app:** pick Farsi / Persian or English, tap the blue mic,
  speak, tap to stop. The transcript is auto-copied; use History, Copy,
  or Share below
- **Anywhere:** turn on the floating button, open any app, tap into a
  text field, tap the Dot A, and speak — words type live. Tap again
  (or ■ Stop in the pill) to finish; Undo removes the whole dictation
- **Switch language:** long-press the floating button (FA ⇄ EN)
- **Hide the button:** drag it to the ✕ at the bottom of the screen,
  or turn it off in AvanAva
- **App language:** ⋯ → Settings → App language → English / فارسی

## <span dir="rtl">دربارهٔ آوان‌آوا</span>

<div dir="rtl">

آوان‌آوا یک برنامهٔ تبدیل گفتار به متن فارسی و انگلیسی برای اندروید است که
کاملاً روی خود دستگاه کار می‌کند. داخل برنامه صحبت کنید، یا با دکمهٔ شناور
روی هر برنامه‌ای — مثل تلگرام و واتس‌اپ — متن را زنده تایپ کنید. صدای شما
هرگز از گوشی خارج نمی‌شود؛ نه سروری در کار است، نه حسابی، نه اینترنتی برای
تشخیص گفتار. رابط برنامه هم به فارسی و هم به انگلیسی در دسترس است.

**اگر Play Protect جلوی نصب را گرفت:** این هشدار طبیعی است، چون برنامه
خارج از فروشگاه Play نصب می‌شود و برای تایپ کردن متن در کادر فعال، از
سرویس دسترس‌پذیری (Accessibility) استفاده می‌کند؛ تشخیص گفتار کاملاً روی
دستگاه انجام می‌شود و کد برنامه متن‌باز است. اگر گزینهٔ «More details» و
سپس «Install anyway» را دیدید، همان را بزنید. اگر فقط «Got it» بود، در
Play Store ← عکس پروفایل ← Play Protect ← تنظیمات (چرخ‌دنده)، گزینهٔ
«Scan apps with Play Protect» را موقتاً خاموش کنید، برنامه را نصب کنید و
بلافاصله آن را دوباره روشن کنید. اگر فعال‌کردن دسترس‌پذیری هم مسدود شد،
از مسیر Settings ← Apps ← AvanAva ← ⋮ گزینهٔ «Allow restricted settings»
را فعال کنید و بعد سرویس را در بخش Accessibility روشن کنید.

</div>

## FAQ

**Does it need internet?**
No. Both models are inside the APK and recognition is fully offline.

**Why is the APK ~71 MB?**
It bundles two speech models (Persian and English) plus voice-activity
detection, so it works immediately with no downloads.

**Why does Android warn me when installing / enabling Accessibility?**
AvanAva is sideloaded (not on the Play Store) and debug-signed, so
Android shows its standard warnings. The Accessibility service only
inserts/undoes your dictated text in the focused field.

**Which phones are supported?**
Android 8.0+ on any CPU: arm64-v8a, armeabi-v7a (32-bit ARM, NEON), x86_64 or x86. On slower phones live typing automatically falls back to insert-on-stop.

**Can I dictate long texts?**
Yes — recognition runs in the background with session segmentation at
pauses and chunked, verified insertion, designed so long dictations
stay responsive.

## Changelog

- **v1.6 Universal** — installs on any Android 8+ phone CPU (arm64 + 32-bit ARM + x86_64 + x86), stability audit (rotation reclamp, overlay permission recheck, model extraction validation, slow-CPU live-typing fallback).
- **v1.5** — Persian/English app language with RTL, compact home
  (lower half at 50%), transparent-logo Settings, Dot A status-bar
  icon, responsiveness improvements
- **v1.4 / v1.4.1** — Calm Dark redesign, bundled English model,
  live committed typing with partial text in the pill, FA/EN
  long-press switching; v1.4.1 startup crash fix + safe mode
- **v1.3 / v1.3.1** — floating button over any app, direct insert +
  Undo, long-text safeguards; v1.3.1 overlay crash fix
- **v1.2** — AvanAva name, Dot A logo, Gradient Halo home, auto-copy
  with "Copied" capsule, contact page

## Building from source

The app is plain Java (no AndroidX, no Gradle) plus a small JNI bridge
to the [tinyasr](https://github.com/dkaraush/tinyasr) Rust library,
compiled as a static library for `aarch64-linux-android`.

This repository contains the app source. The large binary assets are
**not** committed; fetch them before building:

- **Models** (`app/src/main/assets/`): `fa.tzf.gz` (Persian) and
  `en.tzf.gz` (English, upstream `en-ru-uk.tzf.gz`) from
  [tinyasr](https://github.com/dkaraush/tinyasr) /
  [HuggingFace TelegramMessenger/TinyASR](https://huggingface.co/TelegramMessenger/TinyASR),
  plus `silero_vad.onnx.gz` (Silero VAD) from the tinyasr repository
- **Fonts** (`app/src/main/assets/`): Vazirmatn Regular/Bold (`.ttf`)
- **Launcher icons** (`app/src/main/res/mipmap-*/ic_launcher.png`)

You also need JDK 17, Android SDK platform 34 + build-tools 34, NDK
r26d, Rust stable with the `aarch64-linux-android` target, and a
checkout of tinyasr next to this project (see the paths at the top of
`build.sh`). Then:

```bash
bash build.sh
```

`build.sh` runs: cargo build (staticlib) → NDK clang JNI `.so` →
aapt2 compile/link → javac → d8 → zipalign → apksigner (debug key).

Host-side stress tests for the long-text logic live in `tests/`
(`TextLogicTest.java`, `StartupOrderCheck.py`).

## Credits

- Built on **[tinyasr](https://github.com/dkaraush/tinyasr)** by
  dkaraush (GPLv3) — the on-device ASR engine and models
- Silero VAD (MIT) for voice activity detection
- Model training data attribution: see the tinyasr README
  (YODAS v3, CC BY 3.0)
- Vazirmatn font for Persian UI text

## Author

**Avan Samani** — PhD in TEFL. I teach machines to listen in Persian and
students to think in two languages. Both are harder than they look.

- Email: avann.elt@gmail.com
- Telegram: [@avanelt](https://t.me/avanelt)

## License

GPL-3.0-or-later, same as tinyasr. See [LICENSE](LICENSE).
