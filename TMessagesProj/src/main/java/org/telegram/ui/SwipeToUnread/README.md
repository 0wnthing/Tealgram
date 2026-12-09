# Swipe to Unread Chats

Pull up at the end of any chat to preview a chat with new messages. Swipe through the previews or slide along the
avatars, then tap to open it, with no trip back to the chat list.

- **Pull up** at the end of a chat: the usual capsule appears, showing the first unread chat. At the usual threshold
  (the same haptic) a panel comes up: a live preview of that chat on a card, and a row of your unread chats under it.
- **Let go** and the panel stays. **Swipe the card** left or right (it follows the finger, the next chat's card comes in
  beside it), or **drag the row** of avatars: the avatar passing the centre becomes the preview. Tap an avatar to jump
  to it.
- **Scroll the card** up and down to read the chat, as in the chat list's long-press preview; the arrow to jump back
  down appears as you scroll up. Nothing is marked as read until you open the chat.
- **Tap the card** (or the selected avatar): the card grows and the chat opens in place of the one you were in.
- The first item of the row, **All unread**, turns the card into a list of every unread chat; tap one to open it.
- **Pull back** below the threshold before letting go, **tap outside** the card, or press **Back**: nothing happens.

## Credit

The concept, the gesture, the panel's design, its motion and the selection model are by **riveaux**
([t.me/riveaux](https://t.me/riveaux)), from
[riveauxmia/telegram-swipe-to-unread-chats](https://github.com/riveauxmia/telegram-swipe-to-unread-chats). That
repository has an iOS implementation only (`ConceptsTopicSwipe.swift`, on top of Telegram-iOS, which is GPL v2) and no
license file of its own; this Android port follows it and is distributed under the same license as the rest of this
repository (see `LICENSE` at the root).

| Upstream (iOS) | Here (Android) |
| --- | --- |
| `ConceptsTopicSwipe.offersPull` / `overscrollUpdated` / `consumeRelease`: the hooks in the stock pull | `ChatActivity`'s region "Swipe to Unread Chats": the same three hooks on the stock pull (`scrollVerticallyBy`, the list's `onTouchEvent`) |
| `ConceptsTopicSwipeSession`: the states (idle, tracking, pinned, opening), the 0.85 cancel margin | `SwipeToUnreadSession` |
| `loadCandidatesIfNeeded`: the unread chats of the current folder, muted last, the stock pick first, at most 30 | `SwipeToUnreadSource` (reading the chat list in memory) and `SwipeToUnreadOrder` (unit-tested); unread forum topics added first |
| `ConceptsTopicSwipePanel`: the card, the row, the blurred background, the swipe and the flip | `SwipeToUnreadPanel` |
| The row's sizes (66/48/38/30/24 pt), opacities, gap, 56 pt per chat, the rubber band, the 0.15 s flick | `SwipeToUnreadRowMath` (unit-tested; sizes at 0.9) and `SwipeToUnreadRowView` |
| The preview: a `ChatController` in previewing mode | `SwipeToUnreadPreview`: a `ChatActivity` in preview mode, as a long press in the chat list shows it |
| The list of all unread chats | `SwipeToUnreadListView` |
| Opening: push the chat over the current one, the card growing into it | The chat **replaces** the current one, as the stock pull does (both go to the back button's history of pulled chats); the card grows, then the chat fades in over it |
| `ConceptsTopicSwipeTune`, the wallpaper detaching, the autopilot, the recording harness | Not taken |

The motion follows upstream's rules: fades and the row's settle on `cubic-bezier(0, 0.4, 0, 1)`; 300 ms for a flick
of the card, 400–450 ms otherwise.

## Switching it off

`SwipeToUnread.isEnabled(account)` is read when each pull starts. It is off when:

- the server sets `android_killswitch_disable_swipe_to_unread` in the app configuration
  (`AppGlobalConfig.swipeToUnreadKillswitch`), or
- the debug menu's **Disable Swipe to Unread Chats** was tapped (`SwipeToUnread.setLocallyDisabled(true)`).

Off, nothing of it runs: the session is never created, channels and topics have the stock pull to the next unread
channel or topic, and other chats have no pull.

## How it fits the stock pull

The stock pull (`ChatActivity.scrollVerticallyBy`, `ChatPullingDownDrawable`) is unchanged up to the threshold: the
same rubber band, the 110 dp threshold and its haptic, the capsule, the text in place of the input field.

- **When a pull starts**, `swipeToUnreadOffersPull()` reads the unread chats. If there is at least one, any chat can be
  pulled (stock: channels and topics only) and the capsule shows the first one, in any kind of chat, with "Pull up to
  see your unread chats". If there is none, the pull is the stock one: in a channel the capsule offers the next channel
  (in another folder if needed) or a recommended one, as before; in other chats there is no pull.
- **At the threshold** the panel comes up while the finger still holds. Pulled back under 85 % of the threshold, it goes.
- **On release** the panel takes it (it stays up) and the chat springs back under it; the stock "open the next channel"
  never runs while the panel is up, so there are not two gestures for one pull.
- While the panel is up it takes every touch; Back closes it; the swipe back to the chat list is off.
- Opening a chat replaces the current one, as the stock pull does, and both go to the back button's history (long press
  on Back); the opened chat starts at its first unread message.

Not offered: chats with the keyboard or the emoji panel open, previews, Saved Messages screens, scheduled messages,
threads of comments and replies, reports.

## What the row offers

- The unread chats of the list the chat was opened from: its folder, otherwise the main list, or the archive for an
  archived chat. Unlike the stock pull it stays in that list.
- Any kind of chat: private chats, bots, groups, channels, forums, secret chats. Muted chats come last; in a channel,
  the channel the stock pull would open comes first.
- In a forum (a topic, or the whole forum), its other unread topics come first, freshest first.
- Not offered: the current chat, the promoted chat, chats with a restriction reason (as the stock pull), communities
  and channel direct-message admin views, secret chats not set up yet, hidden topics.

## Previews

A live preview is a real chat screen in preview mode, as the chat list's long-press preview, hosted in the card. It is
never resumed: a resumed chat registers itself as the open chat for notifications, the raise-to-ear sensor and the
bulletins, and saves its draft when it goes, all of which belong to the chat the panel is over. So a preview **reads
nothing**: messages are marked as read only by a resumed chat that is not in preview mode, mentions only outside preview mode,
and the reactions and poll votes already there only after an open animation, which a preview never has. (A reaction
that arrives while its message is on the card is marked as seen, as in the chat list's preview.) It can't open screens or dialogs, and if its chat goes away
(deleted, left, blocked) the panel closes instead of the chat under it.

Its list scrolls under the finger and its page-down arrow works, but the panel keeps every other press from it: a tap
opens the chat, a long press does nothing, and a sideways drag swipes the card. The panel scrolls the list itself
(`SwipeToUnreadPreview.scrollBy` and `fling`) rather than handing the finger to the preview's views, which never scrolled
it on a device; only a finger on the page-down arrow reaches the preview, and it is taken back as soon as it moves. So nothing in a preview is played,
voted on, opened or reacted to; a tap on its mention or reaction button opens the chat like any other tap (those
buttons read what they jump to).
A tap that stops a fling only stops it. A "joined Telegram" chat, which the chat screen otherwise reads as soon as it
loads, stays unread in any preview until the preview is opened.

Previews are built when nothing moves (finger off, no animation): the selected chat's first, then its neighbours; at
most three are kept. Until one is ready the card shows the chat's avatar, name and unread count, so swiping never waits.

- **Secret chats** are never previewed live, as in the chat list: the card shows the avatar with a lock and says so.
- **Whole forums** show the static card and open as the chat list opens them (tabs, messages or the list of topics).
- **Topics** are previewed and opened as topics.

## Right-to-left

The row runs from right to left ("All unread" at the right), dragging and flicking follow it, and swiping the card to
the right brings in the next chat. The list's rows are mirrored.
