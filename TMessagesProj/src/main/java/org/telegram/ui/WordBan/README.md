# Word Ban

Hide a word you don't want to read in one chat, for yourself only. Incoming messages still arrive; on this device the
word is covered with a strip or shown as your own text or emoji. The sender and the server know nothing about it.
A port of [Word Ban for Telegram iOS](https://github.com/gorkiy9/Telegram-WordBan) by gorkiy9.

- **Ban a word**: long-press an incoming message, select the word, and pick **Ban a Word** in the selection menu.
- **The sheet**: the word, large, previewing the choice below it, and **Visible** / **Censored** / **Replace**.
  Censored presses a strip over the word from left to right, its free end lifted until it lies flat. Replace shows a
  field for your text or emoji: the word moves back behind it (smaller, blurred, fading downwards) and what you type
  appears in front, letter by letter. **Similar Words** (on by default) also catches the word stretched
  ("deeeadline"), its forms ("deadlines", "дедлайнами") and its beginning stretched ("deadliii"); the footer shows an
  example of each, made from the word. **Ban Word** bans it for 1 Day, 1 Week (default), 1 Month, 3 Months, 6 Months,
  1 Year or Forever; a toast offers Undo. For a word already banned the sheet opens on its ban, with **Save**, and
  Visible shows **Unban Word**. Selecting a replacement on screen opens the ban of the word it stands for.
- **In the chat**: every incoming message with the word (whole word, any case) is changed at once, old messages
  included; strips on messages on screen are pressed on with the same motion. Captions count too. The time says
  **banned word** (**banned words**), as it says "edited": "banned word, edited 12:00".
- **Message menu**: **Show Word** / **Hide Word** (**Show Words** / **Hide Words**) for that message, for this run of
  the app, and **Unban "word"** for each banned word in it, with Undo.

Display only: the message is never changed. The menu's Copy, Reply, Forward and a quote use the message's own text.
Bans are kept per account and per chat in the app's private `word_ban` preferences; they don't sync to other devices
(Telegram's servers have nowhere to keep them).

Outside the bubble the words are hidden too: the chat list's preview of the chat, notifications (a censored word
shows as blocks, ████), the quote or preview of a replied message, and the pinned message bar.

| File | What |
| --- | --- |
| `WordBanMatcher`, `WordBanRule` | Words, case folding, Similar Words, matches (unit-tested, no Android) |
| `WordBan` | Storage, Show Word, and applying the bans to a message's text and caption (`MessageObject.generateLayout`, `generateCaption`) |
| `WordBanSpan` | The strip over a censored word, and its press-on motion |
| `WordBanSheet`, `WordBanPreviewView` | The sheet and its preview of the word |

Hooks: `TextSelectionHelper` (the selection menu item), `ChatActivity` (the sheet from the selection, the message menu,
re-laying out the chat's messages on `NotificationCenter.wordBanUpdated`, quotes from the message's own text),
`ChatMessageCell.timeString` (the "banned word" label), its redraw while strips are pressed on, and its reply panel;
`DialogCell` (the preview), `NotificationsController` (`getStringForMessage`, `getShortStringForMessage`) and the
pinned bar in `ChatActivity`.
