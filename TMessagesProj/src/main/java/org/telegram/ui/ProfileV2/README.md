# Profile v2 on Android

A port of Telegram-iOS's Profile v2 profile screen (`submodules/TelegramUI/Components/PeerInfo/Profile*`, from commit
8e825174, "Profile v2: the peer info screen rebuilt in ComponentFlow", and the work after it), in stages.

## Switching it off

`ProfileV2.isEnabled(account)` is read at every profile open. Today's profile (`ProfileGiftsView`) comes back when:

- the server sets `android_killswitch_disable_profile_v2` in the app configuration (`AppGlobalConfig.profileV2Killswitch`;
  iOS reads `ios_killswitch_disable_profile_v2`), or
- `ProfileV2.setLocallyDisabled(true)` was called on the device.

## Stage 1: the gifts' orbits

The user's pinned collectibles orbit the avatar as liquid glass drops on three tilted rings, the near half of each ring in
front of the avatar and the far half behind it.

| iOS | Android |
| --- | --- |
| `ProfileMotion/ProfileOrbit.swift` | `ProfileOrbit` (with `ProfileOrbitRing`, `ProfileOrbitPulse`) |
| `ProfileMotion/ProfileOrbitPresenceSpring.swift` | `ProfileOrbitPresenceSpring` |
| `ProfileMotion/ProfileGiftSparkles.swift` | `ProfileGiftSparkles` |
| `ProfileMotion/ProfileGiftDropPlacement.swift`, `ProfileModel/ProfileGiftOrbits.swift` (gates), `ProfileGiftDropSurface.swift` (the pull's rubber band) | `ProfileGiftPlacement` |
| `Display/NavigationTransitionSpring.swift` | `ProfileSpring` |
| `ProfileModel/ProfileCollapse.swift` (`ProfileCurve`) | `ProfileCurve` |
| `MetalResources/ProfileGiftDrop.metal` (body, front, light) | `ProfileGiftDropShaders` (AGSL) |
| `ProfileGiftSymbolAtlas.swift` | `ProfileGiftSymbolAtlas` |
| `ProfileGiftOrbitsView.swift`, `ProfileGiftDropView.swift`, `ProfileGiftOrbitsGestureRecognizer.swift` | `ProfileGiftOrbitsView` |

The model is ported line for line and keeps iOS's numbers in iOS points: the view maps one orbit point to
`96 / 120` dp (iOS's avatar is 120 pt, Android's rests at 96 dp). The unit tests are ports of iOS's
(`ProfileOrbitTests`, `ProfileGiftDropPlacementTests`, `ProfileGiftSparklesTests`).

What a drop does, as on iOS:

- **The orbit**: the drops keep formation (one speed, an equal share of the circle each; a drop knocked out of place
  catches up), smaller behind the avatar and larger in front, smaller the more there are. New gifts spring in, removed
  ones shrink out.
- **Grab**: a touch-down on a drop takes it at once (the avatar's tap below does not fire); it grows three times, its
  liquid trails the finger, and thrown it flies back to its ring knocking the others on its way and going around the
  avatar. A short still tap opens the gift.
- **Spin**: a horizontal drag elsewhere in the gifts' area turns every ring; a vertical one goes to the page's scroll.
- **Scroll**: as the header pulls up into the camera cutout, the drops spiral into the avatar (nearer ones first) and fade.
- **The photo**: as it opens, the drops fly off past the screen's edges and melt; they come back once it is half closed.
- **The drop**: the haze of the gift's backdrop colour with a breathing, liquid edge, a halo, a snow globe of the gift's
  symbol (stars that drift, twinkle and swirl up when the drop is shaken), the glass (rim, groove, glint, specular,
  fresnel), the sticker floating inside it (playing while held), and the drops' coloured light on the avatar's rim.

Differences from iOS, by necessity:

- **The shaders need Android 13** (AGSL). Below it a drop is a tinted glass ball with its rim and highlight and its
  sticker, without the liquid and the stars. The ball is never drawn on Android 13 and up: a software canvas (a
  snapshot, such as the blur behind a sheet, where the framework refuses a `RuntimeShader`) gets the sticker alone for
  that one drawing, and a shader that failed to build would leave the sticker alone too. The rim light, the glints and
  the lens skip software canvases; the club's light draws its gradients there. None of them is switched off for the
  screen by a snapshot.
- **No baked motion.** iOS bakes the drops' motion into render-server keyframes during the open and the page's flights
  (`ProfileGiftOrbitBake`, `docs/superpowers/specs/2026-11-18-profile-gifts-baked-motion-design.md`), because its live
  orbit runs on the main thread while Core Animation plays the page. Android draws the page and the drops in the same
  frames, so the live orbit runs from the open's first frame: the bake's goal (the drops move from the start) holds
  without it.
- The drops are drawn at their size on screen each frame, so there is no fixed Metal surface scaled as a layer
  (`profileGiftDropSurface`).

## Stage 2: the music and the night club

While this peer's saved music plays, the profile dances to it: the drops pulse on the beat and the formation speeds up
with the energy, the avatar beats, and on a coloured profile the header goes into a night club (it dims, each drop
throws a pool of its colour, the beat flashes behind the avatar, the drops glow neon).

| iOS | Android |
| --- | --- |
| `AudioFeatureExtraction/AudioFeatureExtractor.swift` | `ProfileAudioFeatureExtractor` (its own radix-2 FFT in place of vDSP) |
| `MediaPlayer/MediaPlayerAudioFeatureTap.swift` | `ProfileMusicTap`, `ProfileMusicTapSink` |
| `ProfileMusicAnalysis/ProfileMusicAnalysis.swift` | `ProfileMusicPulse`, `ProfileBeatMath`, `ProfileMusicAnalysis`, `ProfileMusicLiveAnalysis` |
| `ProfileScreen/ProfileMusicPulseSource.swift` | `ProfileMusicPulseSource` |
| `ProfileModel/ProfileMusicClub.swift` | `ProfileMusicClub` |
| `PageCore/ProfilePageCore+Music.swift` (the ticker, the club channel, the dance) | `ProfileMusicDance` |
| `MetalResources/ProfileClubLight.metal`, `ProfileClubLightView.swift` | `ProfileClubLight` (AGSL) |

As on iOS there is no second decode of the track: the music player's audio sink (`VideoPlayer`'s, for
`MediaController`'s music player only) hands the decoded PCM to the tap while a profile listens, and the analysis runs on
the tap's thread. The frames are stamped with the buffers' presentation times and the playout position comes from the
same sink, so the beat lines up with what is heard. The tests are ports of iOS's (`ProfileMusicAnalysisTests`), plus an
FFT check and a run at Android's shorter decode lead.

The music island (`ProfileMusicView`) follows iOS's d6a9f806: a tap plays or pauses this peer's music once it is the
player's list, and a long press opens the playlist.

Differences from iOS:

- **The decode lead** is measured (the newest frame's time less the playout's) instead of iOS's fixed 2 s: Android's
  sink decodes a few hundred milliseconds ahead.
- **The long press** opens today's player sheet, which shows the playlist under the playing track. It needs a track, so
  when none of this peer's music plays the first track starts (iOS opens the list without playback).
- **The club's light** is drawn in the header's backdrop (`TopView`), clipped to it: Android's cards are not over a
  screen-wide backdrop, so they are not re-tinted. Below Android 13 the light is drawn with radial gradients.
- **The cards and tab islands** are not re-sampled darker in the club (iOS's `profileClubDimmed`): today's Android cards
  sit on the list, not on the backdrop.

## Stage 3: the lens

Each drop refracts what is behind it (iOS's slice 8d, `ProfileGiftLensLayers`, `profileGiftLensMapFragment` and
`profileGiftLensMaskFragment`): the middle magnifies about 3.3 times, towards the rim the backdrop is pulled in from
further out and squeezed into a ring, and the liquid sways it a little. The curve and its strength are iOS's
(`ProfileGiftDropShaders.lensProfile`, `LENS_STRENGTH` 3.5).

iOS renders a displacement map and lets Core Animation's backdrop filter move the capture by it. Android has no backdrop
filter, so each drop has a `RenderNode` that holds a capture of what is behind it, and the lens shader (`LENS`) is that
node's `RenderEffect`: it samples the capture at the shifted point and masks it by the drop's shape. The capture is
recorded once a frame: the header's backdrop (`TopView`, with its pattern and the club's light) for the drops behind
the avatar, and the backdrop with the avatar over it for the drops in front. Android 13 and up; without AGSL the drops
are drawn as before.

Differences: iOS's capture also holds the other drops behind a drop and is blurred by half a point; Android's holds the
backdrop and the avatar only, unblurred. Android has no Reduce Transparency setting to turn the lens off.

## Stage 4: the glints, TalkBack, the switch

- **The glints** (iOS's `layoutLights` and `Glints.swift`): a drop within 130 pt of an action button lights the
  button's edge on its side in its colour (`ProfileGiftGlints`, the light shader's button branch as `GLINT`), drawn over
  each button's glass by `ProfileActionsView`.
- **TalkBack** (iOS's `accessibilityElements`): each shown drop is a button named by its gift and number, top to bottom
  and left to right, that opens the gift; none while the drops take no touches.
- **The debug menu** (long press on the version in Settings) has "Disable Profile v2" / "Enable Profile v2", the local
  switch (`ProfileV2.setLocallyDisabled`); profiles opened after it use the chosen screen.

## Stage 5: the gifts over the titles, the colour over the whole page

Two deliberate departures from iOS, asked for on Android.

- **The gifts in front of the avatar are over the name, the status and the buttons.** On iOS both gift containers are
  under the header's content node (the titles and the buttons), and the drops keep out of their strip. Here the front
  view is the last child of the header's container, drawn after everything in it (also after what the container draws
  over its children: the status's transition text and the photo set by the user), so the drops in front of the avatar
  pass over the name, the status, the action buttons and the music and balance pills. The drops behind the avatar stay
  under everything, as before.
  - **The lens** (Android 13+) of a drop in front samples the header's backdrop and everything the container draws under
    the front view (`LensBackdrop.drawFront`, `HeaderContainer.drawUnderGiftsFront`): the titles and the buttons are
    refracted through the drop instead of vanishing behind it. They are drawn as their render nodes, so a change of the
    name or a button shows through a resting drop too. Below 13 the drops are the glass ball, as before, over the titles.
  - **Touches**: being the last child, the front view sees a touch first, and takes only a touch-down on a drop (grab,
    throw, a tap opens the gift); anywhere else the touch falls through to the button, the name or the status under it,
    and a horizontal drag elsewhere in the gifts' area still spins the rings. A drop over a button takes a touch on it, as
    what is drawn on top does; the button is tappable again as soon as the drop moves on.
  - **TalkBack**: the front view answers a hover only over a drop, so exploring the name and the buttons is unchanged,
    and it no longer announces itself as an empty, screen-wide element.
- **A coloured profile is coloured all over** (iOS's `ProfileColorExtent.page`; iOS ships `.header` since 2026-11-26).
  The header's gradient (a profile colour or a collectible's) goes on behind the rows' cards and the media pages, fixed
  to the screen as the header's is, with the night club's light over it (its dim and its pools reach the whole page, so
  no seam at the header's bottom). The texts between the cards (the footers, the version) turn white. The pattern of the
  gift stays in the header, as on iOS.
  - **The rows' cards take the colour too** (iOS's `ProfileCardStyle`, ported in `ProfileCardStyle.java`): a card is the
    page's edge colour darkened (black in overlay blend, then black), a darker solid pane of the page; the darkest
    colours get a card lifted with white. Its values and the action rows' titles are white (red ones too), its labels a
    soft white barely tinted (saturation at most 0.3, contrast at least 3.5:1), its separators white at 15 %; near-black
    texts only on a card white would not read on. The
    rows that paint their own background (business hours, location, premium, the bot's app) take the card's colour from
    the same provider, the channel's header too. A fading card (a row changing, the bio expanding) shows the page under
    it, not the theme's background. Over the media, the rows' card corners are not drawn over the glass of their header
    (`RecyclerListView.setSectionsCornersClipTop`), and the tabs' glass takes the card's colour (`PageTabsGlassColors`). The
    sections take the card's fill from `SectionsBackdrop.sectionColor`; the cells take their colours from a provider of
    their own (`getCellsResourcesProvider`) that maps the theme's keys to the card's, and are recoloured in 20 steps as
    the colour comes or goes (`updateCellsColorProgress`), not on every frame. The bio's text, drawn with the theme's
    shared paint, takes its provider's colour for its draw (`AboutLinkCell.drawText`). The media pages' cards (groups,
    voice, links, files…) take the card's colour too, their rows the same provider. The linked channel's latest post
    takes the card's texts (the chat row's keys are mapped too). A row's options (copy, call…) and its pressed card under
    them are in the card's colours (`makeRowOptions`, `RecyclerListView.getClipBackground`).
    
  - The page is drawn by `TopView.drawPageBackdrop`: by the rows' list under its cards, by the media pages as their
    background, by the sections' decoration as the corners of the cards (`RecyclerListView.SectionsBackdrop`, which
    `BitmapSectionsItemDecoration` draws instead of its corner bitmaps and background rectangles while it is active),
    and into the glass's capture, so the glass over the page (the tabs, the header's buttons) is tinted by it.
  - It fades with the gradient (the open from a chat's avatar, a colour that comes or goes). It stays as the media take
    the screen (the stories, the posts, the gifts): the pages are on it, and the progressive blur of their header blurs it
    and is tinted with the page's colour (`headerFadeColor`, `updateHeaderFadeColor`) instead of the theme's; the name, the
    counter and the header's icons stay the coloured header's white (`getMediaHeaderColorProgress`), so nothing switches
    as the media come, only the blur fades in.
  - **The collapse**: a coloured profile keeps its colour as the header collapses (the header's simple glass would put a
    plain band over a coloured page); the rows go under the coloured bar, the name and the icons stay white.
  - Without a colour, and with Profile v2 off, nothing changes: the sections draw their bitmaps over the grey page.
