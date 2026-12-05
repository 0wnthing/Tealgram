# Multi-Action Swipe

Reply isn't the only action you use all the time. Swipe a message left as usual, and instead of stopping at **Reply**,
keep the finger down and slide **up** or **down**:

- **↑ Forward**
- **← Reply** (the usual swipe, in the middle)
- **↓** depends on the message: **Copy** for text, **Save to gallery** for photos, videos and albums, **Save to GIFs**
  for GIFs, **Add to Favorites** (or **Remove from Favorites**) for stickers, **Save to downloads** / **Save to music**
  for files and music.

Move the finger back past the reply threshold and the slots collapse; releasing then does nothing.

## Credit

The concept, the gesture and the capsule's design and animations are by **riveaux**
([t.me/riveaux](https://t.me/riveaux)), from
[riveauxmia/telegram-multi-action-swipe](https://github.com/riveauxmia/telegram-multi-action-swipe) (Telegram-Android
and Telegram-iOS, November 2026). That repository's Android code (`ConceptsSwipeActions.java`) is written on top of
Telegram-Android, which is GPL v2; this adaptation is distributed under the same license as the rest of this repository
(see `LICENSE` at the root). The upstream repository has no license file of its own.

What was taken and what changed:

| Upstream | Here |
| --- | --- |
| `ConceptsSwipeActions.java`: the capsule, its springs, the labels, the haptics | `MultiActionSwipeView` (no static session: ChatActivity owns it; no software layer: the shadow is drawn by the hardware renderer on Android 9+, none below) |
| The slot selection in `ConceptsSwipeActions.update` (dead zone, pitch, hysteresis) | `MultiActionSwipeTrack`, with unit tests |
| Which actions a message gets (`slotsFor`, by message type, `noforwards` only) | `ChatActivity.multiActionSwipeSlots`: the message's own long-press menu (`fillMessageMenu`), so the swipe never offers what the menu doesn't |
| The offline demo (`ConceptsDemo`), the autopilot, the demo assets, the `ConnectionsManager` / `LaunchActivity` hooks | Not taken |

## Switching it off

`MultiActionSwipe.isEnabled(account)` is read at the start of every swipe. The stock swipe-to-reply comes back when:

- the server sets `android_killswitch_disable_multi_action_swipe` in the app configuration
  (`AppGlobalConfig.multiActionSwipeKillswitch`), or
- the debug menu's **Disable Multi-Action Swipe** was tapped (`MultiActionSwipe.setLocallyDisabled(true)`).

Off, nothing of it runs: no capsule is created and the reply circle and release are the stock ones.

## How it fits the stock swipe

The stock swipe in `ChatActivity`'s list (`processTouchEvent`) is unchanged up to the threshold: the same start
conditions (which messages can be swiped at all), rubber band, 50 dp threshold, its haptic and its spring back. The hooks:

- tracking starts: `multiActionSwipeStart()` creates the capsule for a `ChatMessageCell` (not for the wallet's
  `ChatActionCell`, whose swipe stays stock);
- every move: `multiActionSwipe.update(dx, y)`;
- release: `multiActionSwipeRelease(...)` returns `RELEASE_REPLY` (the stock reply code runs, including the "reply in
  another chat" picker where you can't post), `RELEASE_HANDLED` (another slot ran, a dimmed slot was chosen, or the
  gesture was cancelled) or `RELEASE_STOCK` (the capsule never opened: the stock 50 dp rule decides);
- `drawReplyButton` skips the stock circle while the capsule stands in for it;
- text selection starting and `onPause` cancel the swipe.

The slots come from `fillMessageMenu` for the swiped message and its album (as a long press would build the menu),
with the menu's own removal of Save and Forward for hidden sensitive media. A slot the menu doesn't offer is shown
dimmed; releasing on it gives a reject haptic, and when copying and forwarding are restricted (protected chats and
channels, bots' protected content) the same explanation the menu shows, as a bulletin. The chosen action runs the menu's
own `processSelectedOption`, so Forward opens the usual chat picker with the album, Save checks the storage permission,
Copy shows the "copied" toast, and so on.

- **Protected content** (`noforwards` on the chat, the user or the message): Forward and Copy / Save are dimmed.
- **Secret chats**: Forward is dimmed (the menu has none); Copy and Save follow the menu.
- **Channels** where you can't post: Reply opens the picker to reply in another chat, as the stock swipe does.
- **Right-to-left**: the stock swipe is a leftward swipe in every language and the reply circle sits at the right edge,
  so the capsule does too, with its labels to its left, centered on their plates.

## Numbers

From upstream (in dp): slot 38, capsule padding 5, spacing 7 (a pitch of 45), dead zone 14, hysteresis 6, threshold 50
(the stock one). The capsule is kept 8 dp inside the visible part of the list, so a tall message's capsule isn't cut by
the action bar or the input field.
