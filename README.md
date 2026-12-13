<div align="center">

# Leafpress

**A lightweight, zero-ads, 100% offline Android PDF toolkit & distraction-free e-book reader built with Kotlin, Jetpack Compose, and Material 3 Expressive.**

[![Latest Release](https://img.shields.io/github/v/release/kazianas-17/Leafpress?style=for-the-badge&color=4CAF7D)](https://github.com/kazianas-17/Leafpress/releases/latest)
[![Platform](https://img.shields.io/badge/Platform-Android-3DDC84?style=for-the-badge&logo=android&logoColor=white)](https://github.com/kazianas-17/Leafpress/releases)
[![Kotlin](https://img.shields.io/badge/Kotlin-Jetpack%20Compose-7F52FF?style=for-the-badge&logo=kotlin&logoColor=white)](https://kotlinlang.org)
[![Zero Ads](https://img.shields.io/badge/Ads-Zero-2E7D32?style=for-the-badge)](#privacy-first--zero-ads)
[![Offline](https://img.shields.io/badge/100%25-Offline-123728?style=for-the-badge)](#privacy-first--zero-ads)

</div>

---

## Why Leafpress?

Most mobile PDF apps bury simple tasks behind subscriptions, trackers, cloud uploads, or intrusive banner ads. **Leafpress** pairs a fast, on-device PDF workshop with a calm reading room for books—keeping every document private on your phone with zero ads and zero network dependencies.

---

## Features

### Zero Ads & 100% Offline
- **Completely ad-free:** No banners, pop-ups, trackers, analytics, or account logins.
- **Strictly on-device:** All PDF editing, rendering, and book parsing happen locally on your phone. Your files never leave your device.

### PDF Studio Tools
- **Merge PDFs:** Join multiple PDF files into a single document.
- **Split PDF:** Extract specific pages or custom page ranges cleanly.
- **Organize Pages:** Reorder and rotate pages visually.
- **Crop Pages:** Trim unwanted margins cleanly across pages.
- **Combine to PDF:** Turn images and existing PDFs into one unified PDF.
- **Annotate:** Highlight and mark up documents directly on-device.

### Distraction-Free Books Sanctuary
- **Dedicated Books tab:** A quiet reading space strictly for **EPUB** and **PDF** books—completely free of PDF editing tools and clutter.
- **Immersive reading controls:** Auto-hiding top bar, native EPUB cover page viewing, chapter navigation drawer (locked against accidental scroll swipes), bookmarks, highlights, and saved reading progress.
- **Reading Comfort themes:** Switch instantly between **Light**, **Warm Sepia**, **Dark**, and **Pure Black (AMOLED)**, plus customizable typography and spacing for EPUBs.

### Multi-Format Viewer & Instant Quick Preview
- **Wide format support:** Open and read **PDF**, **EPUB**, **DOCX**, **Markdown (`.md`)**, **HTML**, and **Plain Text (`.txt`)** natively.
- **Crisp high-DPI PDF zoom:** Smooth 2D pinch-to-zoom and panning with sharp re-rendering for fine text and dense tables.
- **Quick Preview from other apps:** Open documents directly from WhatsApp, Gmail, or your file manager in a fast, zoomable preview—then tap **⋮ → Open in Leafpress** whenever you want to import and keep them.

### Material 3 Expressive & Deep Theming
- **Flexible dark modes:** Choose **System**, **Light**, **Dark**, or true **Pure Black (AMOLED)**.
- **Dynamic Color + 6 Curated Palettes:** Supports Material You Dynamic Color on Android 12+, plus 6 handcrafted expressive palettes (**Indigo Pulse**, **Emerald Grove**, **Crimson Coral**, **Amber Sunset**, **Ocean Teal**, and **Amethyst Violet**) for Android 11 and below or custom styling.
- **Native polish:** Custom botanical adaptive icon (with Android 13+ Monochrome Themed Icon support) and smooth AndroidX SplashScreen launch transition.

---

## Download & Installation

Download the latest signed APK directly from the **[Releases](https://github.com/kazianas-17/Leafpress/releases/latest)** page:

| APK File | Best For |
| :--- | :--- |
| `Leafpress-arm64-v8a-release.apk` | **Recommended** — Almost all modern 64-bit Android phones |
| `Leafpress-armeabi-v7a-release.apk` | Older 32-bit Android devices |
| `Leafpress-x86_64-release.apk` | 64-bit x86 tablets, Chromebooks, and emulators |
| `Leafpress-universal-release.apk` | Works on any Android device (larger file size) |

> **Tip:** If you are unsure which architecture your phone uses, download **`Leafpress-arm64-v8a-release.apk`** first—or use **`Leafpress-universal-release.apk`** for universal compatibility.

---

## Screenshots

<!-- Add your app screenshots to a `screenshots/` folder in your repo and uncomment below -->
<!--
| Home | Books Sanctuary | EPUB Reader | PDF Tools |
| :---: | :---: | :---: | :---: |
| ![Home](screenshots/home.png) | ![Books](screenshots/books.png) | ![EPUB](screenshots/epub.png) | ![Tools](screenshots/tools.png) |
-->

---

## Tech Stack

- **Language & UI:** Kotlin, Jetpack Compose, Material 3 Expressive (`M3 Expressive`)
- **Architecture:** MVVM & Clean Architecture, Kotlin Coroutines & StateFlow
- **PDF Engine:** Android `PdfRenderer` (hardware-accelerated viewing) & `PdfBox-Android` (on-device manipulation)
- **Document Parsing:** Native Android `XmlPullParser` + `ZipInputStream` (lightweight pure-Kotlin EPUB & DOCX parsing)
- **Persistence & Media:** Room, SharedPreferences/DataStore, Coil, AndroidX `SplashScreen` API
- **CI/CD:** Automated multi-ABI signed APK builds via GitHub Actions

---

## Building from Source

1. Clone the repository:
   ```bash
   git clone [https://github.com/kazianas-17/Leafpress.git](https://github.com/kazianas-17/Leafpress.git)
   cd Leafpress
   ```
2. Build a debug APK (requires JDK 17 and Android SDK):
   ```bash
   ./gradlew assembleDebug
   ```
3. The compiled APK will be generated in `app/build/outputs/apk/debug/`.

---

## License

Licensed under the GNU General Public License v3.0 — see the LICENSE file for details.
