# In-app updates

The app updates itself the way Telegram's own beta builds do: it checks for a newer
version, shows the "Update Telegram" banner and sheet, downloads the APK with a
progress bar, then opens Android's installer. The only difference from Telegram is
where it looks: the latest GitHub Release of this repo (`UPDATE_REPO` in
`gradle.properties`) instead of Telegram's servers. The repo has to be public.

It checks when the app opens or comes back to the foreground, then every 20 minutes
while it is open (once a day while it is in the background), same as Telegram's beta.
You can also force a check from the debug menu ("Check for app update").

## Publishing a release

1. In `gradle.properties`, raise `APP_VERSION_CODE` (for example 7407 to 7408).
   Change `APP_VERSION_NAME` too if you like. The app only offers a release whose
   code is higher than the installed one.
2. Build as usual, with the same signing key as the installed app:
   `./gradlew :TMessagesProj_App:assembleAfatRelease -PAPP_ID_SUFFIX=.beta`
3. On GitHub, open Releases, then "Draft a new release":
   - Tag: `v<APP_VERSION_NAME>-<APP_VERSION_CODE>`, for example `v13.4.5-7408`.
   - Description: what's new. It is shown in the update sheet.
   - Attach the APK (any name ending in `.apk`).
   - Publish it. Drafts and pre-releases are ignored.

Set `-PUPDATE_REPO=` (empty) when building to turn update checks off.
