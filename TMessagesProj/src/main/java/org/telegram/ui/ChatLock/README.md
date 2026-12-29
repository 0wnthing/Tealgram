# Chat Lock

Lock single chats behind their own PIN (or password), separate from Telegram's passcode.

- **Chat Lock page**: long-press **Passcode Lock** in Privacy and Security. The first time, you create the PIN (or
  switch to a password); after that the page asks for it. On the page: Change PIN, Unlock with Fingerprint, Auto-lock
  (Immediately, 1 min, 5 min, 1 h, 5 h), Hide Message Previews, the list of locked chats with **Add Chats** (tap one to
  unlock it), and **Turn Off Chat Lock** (asks for the PIN, then deletes it and unlocks every chat).
- **A chat's Lock Settings**: long-press the chat's picture at the top of the chat. Chat Lock on or off (asks for the
  PIN), and the chat's own Hide Message Previews and Auto-lock; **Default** follows the Chat Lock page.
- **Opening a locked chat** from anywhere (the list, search, a notification, a link, a share, a bubble, its profile
  from somewhere else) shows a popup with the PIN pad, or fingerprint first when it is on. The chat isn't created until
  the PIN is right, so nothing is marked as read.
- **Locking right away**: in a locked chat, long-press the back button. With chats to go back through, Telegram's
  history menu shows as usual instead.
- **Auto-lock** counts from leaving the chat or Telegram going to the background. A photo, the comments, a permission
  dialog or a picker over the chat is not leaving. A chat that locked while Telegram was away is covered when Telegram
  comes back, and a chat that locked under another screen asks before Back shows it. Restarting Telegram locks
  everything.
- **Outside the chat**: with Hide Message Previews on, locked chats show spoiler dust in the chat list and "Locked chat" in notifications
  and widgets; search leaves them out. Replies from notifications, a watch or the car are refused for locked chats,
  whatever the preview setting. Swipe to Unread skips locked chats.
- **Screenshots** stay allowed; on Android 13+ a locked chat's content is kept out of the recent apps preview.

The PIN is stored only as a salted PBKDF2 hash, in the app's private `chat_lock` preferences, with the list of locked
chats per account (by user id). One PIN for every account; each account has its own locked chats. Logging out of an
account clears its list. Nothing is backed up (Telegram's backup agent saves only login tokens). Five wrong tries wait
5 s, then 5 s more each time, up to 30 s, as Telegram's passcode does. **Forgot PIN?** shows on the popup after a wrong try: every
account with locked chats gives its Telegram cloud password (two-step verification), checked by the server; then a new
PIN is set and the locked chats stay. Without a cloud password, logging out of the accounts with locked chats clears
the PIN (it goes once no account has a locked chat).

| File | What |
| --- | --- |
| `ChatLockState` | Everything that is decided: the PIN, locked chats, a chat's settings, open or not (unit-tested, no Android) |
| `ChatLock` | The app's entry point: account slot to user id, storage, refreshes |
| `ChatLockGate` | Which screen shows which chat, and the hooks in `ActionBarLayout`, `BaseFragment`, `LaunchActivity`, `BubbleActivity`, `RightSlidingDialogContainer` |
| `ChatLockSheet`, `ChatLockPinView` | The popup and its keypad |
| `ChatLockCloudReset` | "Forgot PIN?": the cloud password check |
| `ChatLockSettingsActivity`, `ChatLockChatSettingsActivity` | The two pages |

Built from the idea of the "Protected chats" feature in the owner's earlier Telegram fork, rewritten for this codebase
with its own PIN and a much smaller lifecycle model.
