<div align="center">

<img src="KeyMaker/app/src/main/res/mipmap-xxxhdpi/ic_launcher.png" width="140" alt="Key Maker">

# Key Maker

**Создайте собственную клавиатуру для Android: свои символы, свои шрифты, свой стиль.**

![Android](https://img.shields.io/badge/Android-7.0%2B-3DDC84?logo=android&logoColor=white)
![Kotlin](https://img.shields.io/badge/Kotlin-1.9-7F52FF?logo=kotlin&logoColor=white)
![Build](https://img.shields.io/badge/build-GitHub%20Actions-2088FF?logo=githubactions&logoColor=white)

</div>

**Key Maker** is a highly customizable, lightweight Android keyboard and rich note-taking application built in Kotlin. Designed for linguists, conlangers, multilingual typists, and power users, it lets you create completely custom keyboard layouts with `.ttf`/`.otf` fonts, type across multiple languages with an ultra-fast T9 predictive engine, manage a smart clipboard, search emojis in 16 languages, edit styled notes, and translate text in real time using Gemini AI right inside the keyboard.

---

## ✨ Key Features

### ⌨️ Custom Keyboard Creator & Layout Editor
* **Full Layout Customization:** Design keyboards from scratch or start from built-in presets (QWERTY, ЙЦУКЕН, Greek, Arabic, Hebrew, Kana, IPA, and more).
* **Custom Fonts (`.ttf` / `.otf`):** Import any font file directly into the app and generate layouts from its available scripts.
* **Multi-Page Layouts:** Add multiple letter pages and custom `?123` symbol pages. You can even import all pages (and uniquely edited `?123` pages) directly from another keyboard in your profile.
* **Global & Per-Keyboard Settings:** Customize colors, background photos, key height, gaps, corner radius, text/popup scale, opacity, vibration, auto-capitalization, and **key long-press delay** (150–800 ms) either globally for all keyboards or individually per layout.
* **Smart `?123` Auto-Return:** Type multiple numbers and symbols freely; the keyboard automatically returns to the main layout only after pressing **Space**.
* **Smart `🌐` Switching (MRU):** Quickly toggle between your two most recently used keyboards even if dozens are enabled. Rapid taps cycle further through your history, and long-pressing `🌐` opens a list sorted by recent usage.
* **Duplicate & Export/Import:** Copy any keyboard in one tap, or share individual keyboards (`.kmkb`, including custom fonts and backgrounds) and full backups (`.kmbak`).

### 🧠 Fast Multi-Language T9 Engine
* **Optimized for Entry-Level Devices:** Uses script-aware dictionary filtering, primitive-based SymSpell indexing (`PrimitiveEdgeList`), LRU snapshot caching, and asynchronous off-UI-thread prediction to keep typing lag-free even with 15+ dictionaries enabled.
* **Smart Context & Precision Splitting:** Supports bigram/trigram context predictions, automatic diacritics/hyphens, adaptive finger-offset touch calibration, and percentile-based missed-space splitting that separates concatenated word pairs without breaking prefixed single words.
* **Instant Snippets (Shortcuts):** Define custom triggers (including symbols and digits like `@@`, `/ok`, `11`, or abbreviations) in a zero-rebuild RAM cache. They work in both letter and `?123` modes and expand cleanly on Space or tap.
* **Self-Learning & Rejection:** Learns new words through a lightweight overlay without rebuilding the main index, and lets you undo auto-corrections with Backspace.

### 🌐 Built-In Neural Translator (Gemini AI)
* **Live In-Keyboard Translation (`文A`):** Open the translator bar directly above the keys without leaving your chat or app. As you type on the source language, the translated text is streamed directly into the active cursor position.
* **201 Languages in Alphabetical Order:** Supports living, regional, ancient (Latin, Ancient Greek, Biblical Hebrew, Sanskrit, Church Slavonic, Old East Slavic, Old Norse, Classical Chinese, Sumerian, Akkadian, Gothic, etc.), and constructed languages (Esperanto, Interslavic, Quenya, Sindarin, Toki Pona, Lojban, Klingon, etc.) with quick letter-jump navigation (`A–Z` / `А–Я`) and recent language chips.
* **Auto-Updating Models & Fallback:** Uses Google's automatic `-latest` aliases (`gemini-flash-lite-latest`, `gemini-flash-latest`, `gemini-pro-latest`) with adaptive fallback on 404/429/500/503 errors so the translator stays resilient during high-demand spikes.
* **Bring Your Own Key:** Works directly with your personal free Google AI Studio API key stored locally on your device. Includes a built-in connection tester and a step-by-step setup guide translated into all 16 app languages.

### 📋 Smart Clipboard & Emoji Search
* **Grid-Based Clipboard:** View copied items in a clean two-column square tile grid. Long-press any item to **Pin/Unpin** (pinned items stay at the top and are saved in `.kmbak` backups) or **Delete** it.
* **Persistent Quick-Paste Chip:** Newly copied text appears in the keyboard top bar and stays available while you move the cursor, until you start typing, paste it, or dismiss it.
* **16-Language Offline Emoji Search:** Search ~1,840 emojis using keywords, synonyms, and country names across all 16 languages (`EN`, `RU`, `UK`, `ES`, `IT`, `PT`, `FR`, `DE`, `PL`, `HU`, `TR`, `AR`, `HE`, `ZH`, `KO`, `EO`) with lazy loading, NFD diacritic-insensitive matching, and CJK/Hangul first-character support. Long-press supported emojis for skin-tone variants.

### 📝 Rich Note Editor
* **Formatting & Lists:** Supports custom fonts, headings (`H1–H4`), text size, colors, bold/italic/underline/strikethrough, alignment, line spacing, checklists (`☑`), and true auto-continuing **bulleted** (`• `) and **numbered** (`1. `, `2. `, `3. `) lists with automatic renumbering.
* **Up to 300% Zoom & Stable Scrolling:** Smooth pinch-to-zoom from `50%` to `300%` with accurate scaled cursor tracking that prevents unexpected jumps to the top of the note.
* **Tables, Images & Paging:** Insert customizable 2D tables with drag-to-resize dividers and cell merging, embed photos, switch between continuous and A4 paged modes, and export notes to **PDF, PNG, JPG, HTML, Markdown, or TXT**.
* **Consistent Empty-Line Cursor:** Empty pages and new lines after `Enter` immediately match your selected font, size, and placeholder hint size.

---

## ⚙️ Setting Up the Gemini AI Translator

1. Open **Key Maker → Settings → Keyboard translator (Gemini AI)** (or tap **`文A`** on the keyboard top bar).
2. Tap **Get a free API key (AI Studio)** to open [Google AI Studio](https://aistudio.google.com/apikey) and sign in with your Google account.
3. Click **Create API key**, copy the generated key (starts with `AIza…`), and paste it into the **Gemini API key** field in Key Maker.
4. Choose a model preset (**Flash-Lite** is recommended for the fastest typing response and highest free quota).
5. Tap **Test connection** to verify, then tap **Save**.

> **Privacy note:** Your API key is stored locally on your device and sent only directly to Google's Gemini API when you use the translator. Never share screenshots containing your API key.

---

## 🌍 Localization

The interface and emoji search index are localized into **16 languages**:
English, Russian, Ukrainian, Spanish, Italian, Portuguese, French, German, Polish, Hungarian, Turkish, Arabic, Hebrew, Chinese, Korean, and Esperanto.

---

## 🛠️ Tech Stack & Stability

* **Language & UI:** 100% Kotlin + native Android Views (no heavy external UI frameworks).
* **Memory & Performance:** Configured with `android:largeHeap="true"`, global `onTrimMemory()` / `onLowMemory()` hooks (`KeyMakerApp`), bounded `LruCache` for images and translations, RAM-cached atomic JSON writes (`.tmp` → `renameTo`), memory-bounded Undo/Redo stack, and background executors for T9 indexing, predictions, photo imports, and backups.
* **Requirements:** Android 7.0+ (API 24+), `compileSdk 34`, `targetSdk 34`, Java 17.
* **Current Version:** `6.6` (`versionCode 48`)

---

## 📦 Building from Source

1. Clone or download this repository.
2. Open the `KeyMaker` folder in **Android Studio**.
3. Run **File → Sync Project with Gradle Files**.
4. Build via **Build → Generate App Bundles or APKs → Generate APKs** (or run directly on a connected device).

> **Tip for aggressive battery-saving devices (e.g. Doke OS):** Set Key Maker's battery mode to **Unrestricted** in system settings so the OS does not terminate the keyboard in the background.
