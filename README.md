# PDF Reader & Annotator

A fast, private PDF reader for Android with built-in annotation tools: draw, highlight, add notes,
write typeset math, and export the result as a new PDF. Everything stays on your device.

<img src="docs/icon.png" alt="App icon" width="96" align="right">

## Features

**Reading**
- Library of recent documents with covers and reading progress
- Continuous scrolling, pinch and double-tap zoom, resume where you left off
- Go to page, bookmarks, night mode, tap to hide the controls

**Annotating**
- A floating *island* with pen, marker, text, math and eraser tools
- Text and math are shown live on the page while you type, and you can tap to move them
- Undo and redo, a full color wheel (with hex codes and saved colors), pen-width pickers, two-finger scroll and zoom while drawing
- Annotations are stored in page coordinates, so they stay in place at any zoom
- Autosave, and export to a new annotated PDF

**Math**
- Type equations and get them typeset on the page, with a live preview and symbol buttons

| Type | Result |
| --- | --- |
| `(a+b)/2` | fraction |
| `x^2`, `a_n`, `x_(i+1)^2` | power, subscript |
| `sqrt(x+1)` or `√(x+1)` | square root |
| `sum_(i=1)^(n) i`, `int_(0)^(1) x` | sum, integral |
| `pi`, `theta`, `alpha`, `inf` | Greek letters and infinity |
| `<=`, `>=`, `!=`, `->` | ≤ ≥ ≠ → |

`/`, `^` and `_` apply to the single item beside them: a number, a letter, a function call such as
`sin(x)`, or a `(group)`. Write `(n(n+1))/2` to put a longer expression over 2.

## Install

Download the latest APK from the [Releases](../../releases) page and open it on your phone.
Android will ask you to allow installing from your browser or file manager the first time.
Requires Android 7.0 (API 24) or newer.

## Build from source

```bash
./gradlew :app:assembleDebug
```

The APK is written to `app/build/outputs/apk/debug/app-debug.apk`. You need JDK 17 and the Android
SDK (platform 35), or simply open the folder in Android Studio.

Every push is built by GitHub Actions, and the APK is attached to the run as an artifact.
Pushing a tag such as `v3.1` also publishes a release.

## Project layout

```
app/src/main/java/com/example/pdfannotator/
  LibraryActivity.kt     home screen
  ReaderActivity.kt      reader, island and dock
  ReaderView.kt          scrolling, zoom, drawing and page rendering
  NoteEditor.kt          text and math input panel
  MathLayout.kt          typesetting engine for typed math
  Annotations.kt         annotation types and JSON format
  AnnotationStore.kt     per-page storage, undo and redo, autosave
  PdfDocumentSource.kt   page rendering and PDF export
  Library.kt             recent documents, covers, bookmarks
```

The app uses only Android's built-in `PdfRenderer` and has no third-party runtime dependencies.

## Known limitations

- Exported PDFs contain each page as an image with the annotations drawn on top, so the original
  text is no longer selectable or searchable, and links are lost.
- No text search, text selection or password-protected PDFs.
- Undo history is cleared when a document is reopened (annotations are kept).
- The highlighter is freehand and does not snap to text.

## Security note

`app/debug.keystore` is a **public key for test builds only**. It lets new builds install over older
ones. Anyone can sign an APK with it, so never use it to publish the app.

## License

[MIT](LICENSE)
