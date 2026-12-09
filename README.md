# Document Viewer

A simple office document viewer for Android. It only shows documents; it never edits them.

## Features

- Opens documents from the phone with the **Open document** button, or from other apps with **Open with** or **Share**
- The document scrolls from top to bottom, with pinch zoom
- Tap the page to hide the bars and read full screen
- The position is shown at the bottom as a percentage
- Text size (A− / A+) and Light, Sepia and Dark themes, remembered between sessions
- Links to headings and bookmarks inside the document work; links to websites do nothing
- Recent files with their type and position, each reopening where you left off

## Supported formats

- **DOCX** (Word) and **ODT** (OpenDocument text): paragraphs and headings; bold, italic, underline, strikethrough, text size, colour, highlight and alignment; bulleted and numbered lists; tables with merged cells; pictures (PNG, JPEG, GIF, WebP, BMP and SVG); page breaks shown as a thin line

The format is detected from what is inside the file, not from its name.

## Privacy

No ads, no analytics, no tracking and no logging.

- The app has **no internet permission**, so it can't send anything anywhere. The build removes that permission even if a library asks for it.
- Each document is converted to a single page in the app and shown in Android's built-in WebView with JavaScript, file access and Safe Browsing turned off. The page and its pictures are served from inside the document; any other address gets an empty answer. WebView usage statistics are turned off too.
- No third-party office library is used. Documents are read with Java's built-in zip support and Android's XML pull parser, with limits against damaged or malicious files. All text from the document is escaped, and only checked colours and sizes are used for styling.
- The app only reads the documents you open. It doesn't ask for storage permission.
- The recent files list, positions and settings are stored only in the app's own storage. Remove a file with ✕, or use **Clear recent files**. Removing a file also gives up the app's access to it.
- Android backup and device-to-device transfer are turned off.
- If a document can't be read directly, the app makes a temporary private copy, deleted when the document is closed (or the next time the app starts).
- Only `content://` links are accepted from other apps, never direct file paths.

## Limitations

- Spreadsheets (XLSX, ODS) and presentations (PPTX, ODP) aren't supported yet.
- Old binary Office files (.doc, .xls, .ppt) and password-protected files can't be opened.
- Macros never run, and comments, tracked changes, headers, footers and footnotes aren't shown.
- Charts, SmartArt, equations, shapes, embedded objects and EMF/WMF pictures are shown as a grey box with a label.
- Layout is simplified: fonts, line spacing, indents, columns, text wrapping around pictures and page size aren't kept. Lists use simple bullets and numbers.
- Very long documents are cut short, with a note at the end.
- Files opened with **Open with** or **Share** only appear under Recent when the sending app allows lasting access. Files picked with **Open document** always do.

## Download / build

The app is built by GitHub Actions ([`.github/workflows/android.yml`](.github/workflows/android.yml)) on every push to `main`, or manually from the **Actions** tab (**Android Build** → **Run workflow**).
Only a signed release build is made: minified, without logging, and not debuggable. No debug or unsigned APK is ever built; the build fails if the key is missing.
It is signed with the Document Viewer release key, stored only as GitHub Actions secrets (`DOCVIEWER_KEYSTORE_BASE64`, `DOCVIEWER_KEYSTORE_PASSWORD`, `DOCVIEWER_KEY_ALIAS`), so every new build installs as an update and keeps your recent files.
Download the `DocViewer-release` artifact from the workflow run, unzip it and install `app-release.apk` on the phone.

## License

GPL-3.0, see [LICENSE](LICENSE).
