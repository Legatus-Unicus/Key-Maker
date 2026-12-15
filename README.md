<p align="center">
  <img src="KeyMaker/app/src/main/res/mipmap-xxxhdpi/ic_launcher.png" width="130" alt="Key Maker">
</p>

<h1 align="center">Key Maker v2.0</h1>

<p align="center">
  <b>A customizable keyboard and A4 document editor for Android: custom symbols, custom fonts, custom styling, and a smart multilingual T9 engine.</b>
</p>

<p align="center">
  <a href="https://github.com/Legatus-Unicus/Key-Maker/releases/latest">
    <img src="https://img.shields.io/badge/Download-Latest%20Release%20v2.0-2EA44F?style=for-the-badge&logo=android&logoColor=white" alt="Download Latest Release">
  </a>
</p>

<p align="center">
  <img src="https://img.shields.io/badge/Android-7.0%2B-3DDC84?logo=android&logoColor=white" alt="Android">
  <img src="https://img.shields.io/badge/Kotlin-1.9-7F52FF?logo=kotlin&logoColor=white" alt="Kotlin">
  <img src="https://img.shields.io/badge/Languages-16%20UI%20%7C%2015%20T9-5B7CFA" alt="Languages">
  <img src="https://img.shields.io/badge/build-GitHub%20Actions-2088FF?logo=githubactions&logoColor=white" alt="Build">
</p>

---

## About

**Key Maker** is a system keyboard builder and rich-text A4 note/document editor for Android built with zero external dependencies. You can design a layout from scratch or automatically generate one from any font file (`.ttf`, `.otf`), customize its visual appearance, type with an offline context-aware T9 engine, and write A4-paginated documents with tables, images, and PDF export.

## Key Features

### ⌨️ Keyboard Builder
- **Fully customizable layouts:** edit individual key symbols, long-press popups, key widths, corner radii, and row structure.
- **Independent registers (`abc` and `Shift / ABC`):** assign completely different symbols and long-press lists for normal and Shift states on any key, even if the base glyph has no uppercase counterpart.
- **Multi-page layouts:** add unlimited letter and symbol (`?123`) pages and reorder them directly by dragging page pills with your finger.
- **Flexible functional keys:** customize the bottom row and edge keys (`⇧`, `⌫`, spacebar, enter, layout switcher `🌐`), plus a built-in clipboard manager and emoji panel.
- **Global & per-keyboard themes:** apply shared defaults across all keyboards or give individual keyboards their own look and behavior.

### 🧠 Smart Multilingual T9 Ultra (15 Languages)
- **Noisy Channel model:** scores candidates using tap coordinates, word frequency, and surrounding context.
- **Personal touch calibration:** adaptively learns your finger offset for every key on each keyboard layout.
- **3-word context & grammar:** built-in bigram and trigram databases across 15 alphabetic languages (`RU`, `EN`, `DE`, `UK`, `ES`, `FR`, `IT`, `PT`, `PL`, `HU`, `TR`, `AR`, `HE`, `EL`, `EO`), grammatical agreement checks, real-word context correction, and lookback pair fixes.
- **Automatic diacritics, apostrophes & hyphens:** restores umlauts, accents, apostrophes, and hyphens automatically from active dictionaries.
- **Wrong-layout detector (`⇄`):** detects typing on the wrong keyboard layout (e.g. `ghbdtn → привет`) and fixes it in a single tap.
- **Text snippets & downloadable dictionaries:** define custom shortcut expansions, import your own wordlists (`.txt`, `.csv`, `.gz`), and download frequency dictionaries of up to 50,000 word forms per language.

### 🔤 Font Import
- Import `.ttf`, `.otf`, and `.ttc` font files directly from your device.
- Automatic script detection and layout generation across multiple writing systems (Cyrillic, Latin, Greek, Arabic, Hebrew, Armenian, Georgian, Devanagari, Kana, IPA, and more).

### 🎨 Visual Styling
- Built-in color presets, single-accent palette generator, and custom color pickers for background, keys, text, and action keys.
- Adjustable key height, spacing, corner radius, font scale, opacity, and custom gallery background images.

### 📝 A4 Note & Document Editor
- **Two layout modes:** continuous scrolling sheet or paginated **A4** sheets with automatic flow of text, tables, and images across pages.
- **Rich formatting:** any imported font, custom font sizes, colors, **bold**, *italic*, <u>underline</u>, ~~strikethrough~~, `H1–H4` headings, paragraph alignment, line spacing, and interactive checkboxes.
- **Tables & images:** create tables, drag borders directly on the page to resize columns and rows, merge cells, visually select individual cells, rows, or columns to customize their font, size, and colors, and insert captioned images.
- **Organization & export:** nested folders, full-text search across notes and folders, note duplication, read-only view mode, `Undo/Redo` history, full `.kmbak` backup/restore, and export to **PDF, PNG, JPG, HTML, Markdown, and TXT**.

---

## Installation

### Option 1 — Prebuilt APK (Recommended)
1. Go to the **[Releases](../../releases)** section on the right side of the repository and download **`Key-Maker-v2.0.apk`** from the latest release.
2. Open the downloaded `.apk` on your Android device and confirm installation (allow installation from unknown sources if prompted).

### Option 2 — Build via GitHub Actions
1. Open the **Actions** tab in the repository → **Build APK** → latest workflow run.
2. Download the APK archive under **Artifacts** and install it on your device.

## How to Enable the Keyboard

1. Open **Key Maker** → **Keyboards** tab → tap **Enable** and turn on **Key Maker** in Android system keyboard settings.
2. Tap **Select** (or the globe/keyboard switcher icon on your navigation bar while typing) and choose **Key Maker**.
3. Create a keyboard with **＋ New Keyboard** (or generate one from a font in the **Fonts** tab) and tap **Set Active**.

## Tech Stack

- **Language:** Kotlin
- **Dependencies:** Pure Android SDK (no third-party libraries)
- **Compatibility:** Android 7.0+ (API 24 and higher)
- **UI Localization:** 16 languages (English, Russian, Ukrainian, German, Spanish, French, Italian, Portuguese, Polish, Hungarian, Turkish, Arabic, Hebrew, Chinese, Korean, Esperanto)

---

<p align="center">Made with ❤️ for those who love typing their own way</p>
