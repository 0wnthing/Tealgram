# Customize Screenshot

Take a screenshot of a chat and Telegram offers to make it shareable: hide whole messages, cut phrases out of the
ones that stay, pick a look, and send it as images.

## Credit and license

Concept and original Telegram-iOS implementation by **patso_o** ([t.me/patso_o](https://t.me/patso_o)),
[github.com/patsoooo/Telegram-Customize-Screenshot](https://github.com/patsoooo/Telegram-Customize-Screenshot).

The upstream repository has no license file. Its patch is a change to Telegram-iOS, which is GPL v2, so this port is
treated as GPL v2 like the rest of Telegram for Android (see `LICENSE` at the root). Each file here names the author.

## How it works

1. **Screenshot detected** (`ScreenshotDetector`). On Android 14+ with `Activity.registerScreenCaptureCallback`
   (permission `DETECT_SCREEN_CAPTURE`, normal, granted at install). On older versions with a MediaStore observer, only
   if the app can already read images; it never asks for a permission. Only in an ordinary chat on screen: not secret
   chats, previews, chats with protected content, or while a sheet is open.
2. **Notice** in the chat: "Screenshot taken", with **Customize**. The messages on screen at that moment are kept
   (an album counts whole).
3. **Editor** (`CustomizeScreenshotSheet`, "Share it beautifully"). The subtitle says how many images and messages it
   will make.
   - **Swipe a message left** to hide it (a crossed-out eye appears; a tap of haptics at the threshold). An album
     goes as one. **Undo** brings it back. The last message can't be hidden.
   - **Select text** and tap **Cut from screenshot**: the words turn to spoiler dust. Select cut words again and the
     action reads **Put back in screenshot**.
   - **Themes**: the chat's own look first ("Original"), then Telegram's chat themes; the sun/moon switch gives the
     day or night variant.
   - **Share Screen / Share N Screens** draws the screenshot into images, each no taller than a screen (scaled to the
     screenshot's width), never cutting through a message, and opens the share sheet. Each chat gets them as one album
     (a comment becomes its caption). Afterwards the chat says "Screenshot sent to …".
4. Each image has the date at the top and the plane and "Telegram" at the bottom, both on service pills like the chat's dates, so they read on any wallpaper.

## Files

| File | What it does |
| --- | --- |
| `CustomizeScreenshot` | Kill switches |
| `ScreenshotDetector` | Screenshot detection |
| `ScreenshotMessages` | Copies of the messages, units (message or album), hidden state, pinned edges, cuts |
| `ScreenshotCuts` | Range math for cuts (unit-tested) |
| `ScreenshotPages` | Splitting into images (unit-tested) |
| `ScreenshotTheme` | The look: the chat's, a chat theme, or the app's day/night theme, without touching the chat |
| `ScreenshotPreview` | The screenshot block: wallpaper, date, messages, footer; swipe to hide; text selection; drawing pages |
| `CustomizeScreenshotSheet` | The editor sheet, export |
| `ScreenshotShareAlert` | The share sheet: sends the images as an album, handles paid messages, topics and slow mode |

Small hooks outside this folder:

- `ChatActivity`: starts and stops the detector in `onResume`/`onPause`, shows the notice, opens the sheet (its own
  region, apart from Multi-Action Swipe and Swipe to Unread).
- `TextSelectionHelper.getQuoteActionTitle()`: the quote action's title can be changed by a subclass (default "Quote").
- `ChatMessageCell.ChatMessageCellDelegate.isTextSelectionAlwaysOn()`: text can be selected without the selected look
  (default false).
- `ShareAlert.getCommentText()` and `getSendingMessagesCount()`: for the subclass (defaults keep today's behavior).
- `AppGlobalConfig.customizeScreenshotKillswitch`, the debug menu item, strings, the manifest permission.

## Switches

- Server: `android_killswitch_disable_customize_screenshot` (true turns it off, read at each screenshot).
- Local: debug menu → "Disable Customize Screenshot".

## Not the same as on iOS, and limits

- The messages are copies: the chat's own messages are never changed. Cuts are spoilers on the copy's displayed text,
  so they follow a translation if the chat is translated. Spoiler text is drawn transparent and its custom emoji are
  skipped, so cut words never reach the image.
- A reply preview inside a message still shows the replied message's text, even if that message is hidden or cut.
- Link previews, fact checks, rich (article) messages and open voice transcriptions can't be cut ("This text can't
  be cut").
- One date pill at the top (the oldest message's date), even if the messages span days.
- Before Android 14, detection needs the photo permission the app may already have; without it there is no notice.
