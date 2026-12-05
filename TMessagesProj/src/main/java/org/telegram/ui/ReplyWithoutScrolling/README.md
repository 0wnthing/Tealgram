# Reply Without Scrolling

The chat doesn't scroll down after you send: go through incoming messages one by one and miss nothing. And if your reply
is far from the original, it shows right under it.

- **Send while the chat is scrolled up**: the chat does not move. The keyboard closes, the message lands below, and the
  "scroll down" button's counter, if it shows one, goes up by one.
- **Reply to a message that is far from the end**: the same, and the original gets a **"Your reply"** plate under its
  bubble, so your answer is visible right under the message you answered.
- **Tap the plate**: the chat goes to your reply. **Tap the quote in the reply**: it goes back (today's quote
  navigation; the "scroll down" button also returns).
- A reply to a recent message (close to the end) behaves as today.

The plate is local: only you see it, nothing extra is sent and the message does not change for anyone else. Plates are
kept in memory, so they are gone after the app restarts.

## Credit

The concept, its rules and its numbers are by **riveaux** ([t.me/riveaux](https://t.me/riveaux)), from
[riveauxmia/telegram-reply-without-scrolling](https://github.com/riveauxmia/telegram-reply-without-scrolling)
(Telegram-iOS, December 2026). That repository has iOS code only (`ConceptsReplyStay.swift`,
`ConceptsReplyStayCenter.swift`, `ChatMessageReplyStayFooterContentNode.swift` and a patch); this is a new Android
implementation of the same behavior, distributed under the same license as the rest of this repository (see `LICENSE`
at the root). The upstream repository has no license file of its own.

| Upstream (iOS) | Here |
| --- | --- |
| `ConceptsReplyStay.isFar`: far when the distance from the top of the original's bubble to the newest message is larger than the list height without the keyboard; not on screen counts as far; a reply to another chat is never far | `ChatActivity.replyStayIsFar` + `ReplyStayMath.isFar` (unit tested) |
| `prepareSend` / `didEnqueue`: skip `scrollToEndOfHistory`, close the keyboard 0.05 s after, register the plate 0.55 s after with the keyboard open, 0.02 s without | `ChatActivity.replyStayDecide` / `replyStayApply`, hooked into `processNewMessages` (the plate after 0.45 s / 0.02 s) |
| A near reply keeps the stock behavior; a plain message stays only when the "scroll down" button is shown | `ReplyStayMath.decide` |
| The extra counter, only when the button already shows one | `ReplyStayMath.counterAfterStay` |
| `ConceptsReplyStayCenter`: the in-memory index, "Your N replies", following edits, deletions and the delivery state, the Local → Cloud id change | `ReplyStayIndex`, from the account's notifications (`messageReceivedByServer`, `messageSendError`, `replaceMessagesObjects`, `messagesDeleted`) |
| `ChatMessageReplyStayFooterContentNode`: the stock reply block titled "Your reply", violet, "Not sent · Tap to retry" in red, press to 0.95, tap → first reply | `ReplyStayPlate` + `ChatMessageCell.drawReplyStayPlate` |
| The glass drop from the field into the "scroll down" button, the button's bounce, the liquid-glass reply panel | Not taken: Android has no such glass. The field clears at once and the keyboard closes; the message is not flown into a list position that is off screen |

## How it looks on Android

The plate is the iOS sticker variant for every message: a reply block (a violet line, "Your reply" and the beginning of
your answer) on the wallpaper's service backdrop, right **under** the original. It lines up with the bubble's body (the
tail and the shadow padding left out, as `MessageDrawable` draws it): as wide as the bubble, 3 dp under it, with the
bubble's corner radius. A narrow bubble's plate is wider when its texts need it, growing away from the bubble's side;
under a sticker, a round video or a big emoji it lines up with the media. It appears with a fade and a scale from 0.78
out of the bubble's side while the cell grows (the stock change animation). Putting it inside every kind of bubble (text,
media, captions, voice, files) would have meant changing each of their layouts in `ChatMessageCell`; below the bubble it
is one slot for all of them, like the dice stake's line under a dice.

As the cell grows, the messages after the original keep their place and the ones above move up (the list is anchored at
its bottom), which keeps the place you are reading. On iOS the original's top stays and the messages below move down.

## Switching it off

`ReplyWithoutScrolling.isEnabled(account)` is read at each send and each bind of a message. Today's behavior comes back
when:

- the server sets `android_killswitch_disable_reply_without_scrolling` in the app configuration
  (`AppGlobalConfig.replyWithoutScrollingKillswitch`), or
- the debug menu's **Disable Reply Without Scrolling** was tapped (`ReplyWithoutScrolling.setLocallyDisabled(true)`).

Off, no send stays, no plate is registered and no plate is drawn.

## Hooks outside this folder

- `ChatActivity.processNewMessages`: `replyStayDecide` runs before the list changes, for a batch holding a message just
  sent from this chat (`wasJustSent`, default mode, not scheduled). When the chat stays, the stock
  `moveScrollToLastMessage` / `scrollToLastMessage` is skipped, the message is not given the field-to-bubble flight, and
  the "scroll down" counter goes up by one if it showed one: the stock code already counts every new message, the sent ones included, so `ReplyStayMath.counterAfterStay` takes those back out and adds the send once. The location and shared-contact sends, which scroll down on their own,
  skip that scroll right after a send that stayed.
- `ChatActivity`'s cell delegate: `canShowReplyStayPlate()` (default mode only, not in previews) and
  `didPressReplyStayPlate()` (go to the first reply with the return stack, or retry a failed one with the stock
  `retrySendMessage`, paid messages confirmed as in the menu).
- `ChatMessageCell`: `replyStayPadding` under the bubble (in `onMeasure`, animated through
  `ChatMessageTransitionParams`), drawn in `drawOutboundsContent`, touched before the bubble's own buttons. Every other
  `ChatMessageCellDelegate` returns false for `canShowReplyStayPlate`, so screenshots (Customize Screenshot), previews
  and other lists never show a plate.

## Limits

- Albums: the chat stays, but the original album gets no plate (a plate would have to stretch the group's bottom row).
  An album sent as a reply counts as one reply.
- The reply's time and delivery checks are not on the plate; a failed reply turns it red.
- In memory only, per account; the strings are in `strings.xml` (English).
- No accessibility node for the plate yet.
