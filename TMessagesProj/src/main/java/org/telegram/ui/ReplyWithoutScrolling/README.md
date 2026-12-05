# Reply Without Scrolling

The chat doesn't scroll down after you send: go through incoming messages one by one and miss nothing. And if your reply
is far from the original, it shows right under it.

- **Send while the chat is scrolled up**: the chat does not move. The keyboard closes and the message lands below; it
  does not count as unread.
- **Reply to a message that is far from the end**: the same, and the original gets a **"Your reply"** block at the
  bottom of its bubble, so your answer is visible right under the message you answered.
- **Tap the plate**: the chat goes to your reply. **Tap the quote in the reply**: it goes back (today's quote
  navigation; the "scroll down" button also returns).
- A reply to a recent message (close to the end) behaves as today.
- **Send from a little above the end** (the newest message still on screen, no "scroll down" button): the chat
  glides down to your message instead of jumping there, and the keyboard stays open as today. A send that scrolls down
  never closes the keyboard, so the list doesn't resize in the middle of the scroll.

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
| (the counter) | Your own sent messages never count as unread: the stock code counts every new message, so `ReplyStayMath.counterAfterStay` takes the sent ones back out |
| `ConceptsReplyStayCenter`: the in-memory index, "Your N replies", following edits, deletions and the delivery state, the Local → Cloud id change | `ReplyStayIndex`, from the account's notifications (`messageReceivedByServer`, `messageSendError`, `replaceMessagesObjects`, `messagesDeleted`) |
| `ChatMessageReplyStayFooterContentNode`: the stock reply block titled "Your reply", violet, "Not sent · Tap to retry" in red, press to 0.95, tap → first reply | `ReplyStayPlate` + `ChatMessageCell.drawReplyStayPlate` |
| The glass drop from the field into the "scroll down" button, the button's bounce, the liquid-glass reply panel | Not taken: Android has no such glass. The field clears at once and the keyboard closes; the message is not flown into a list position that is off screen |

## How it looks on Android

The plate is Telegram's own reply block (the colored line, the tinted background, the name and the beginning of the
message, drawn with `ReplyMessageLine` and the stock reply paints and insets) placed **inside the original's bubble, at
its bottom**, with the name replaced by "Your reply" in violet. The time and the reactions stay where they were, above it,
as they do above the comments button of a channel post. A bubble narrower than the block wants is widened. It fades in
as the bubble grows (the stock change animation).

Messages that have no bubble to put it in (photos and videos without a caption, stickers, round videos, big emoji) and
albums get no plate; the chat still stays in place for them.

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
  your own sent messages are taken back out of the "scroll down" counter (the stock code counts every new message). The location and shared-contact sends, which scroll down on their own,
  skip that scroll right after a send that stayed.
- `ChatActivity`'s cell delegate: `canShowReplyStayPlate()` (default mode only, not in previews) and
  `didPressReplyStayPlate()` (go to the first reply with the return stack, or retry a failed one with the stock
  `retrySendMessage`, paid messages confirmed as in the menu).
- `ChatMessageCell`: `replyStayInnerHeight` added to the bubble's height (animated through `ChatMessageTransitionParams`);
  the time, the reactions and bottom-anchored captions move up by it, as for the comments button; the block is drawn
  after the fact check in `drawContent` and touched before the bubble's own buttons. Every other
  `ChatMessageCellDelegate` returns false for `canShowReplyStayPlate`, so screenshots (Customize Screenshot), previews
  and other lists never show a plate.

## Limits

- Albums and messages without a bubble: the chat stays, but the original gets no plate. An album sent as a reply counts
  as one reply.
- A failed reply turns the block red ("Not sent", "Tap to retry").
- In memory only, per account; the strings are in `strings.xml` (English).
- No accessibility node for the plate yet.
