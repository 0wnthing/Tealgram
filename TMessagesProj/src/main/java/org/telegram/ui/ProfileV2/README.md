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
  sticker, without the liquid and the stars. A shader that fails to build falls back the same way.
- **No baked motion.** iOS bakes the drops' motion into render-server keyframes during the open and the page's flights
  (`ProfileGiftOrbitBake`, `docs/superpowers/specs/2026-11-18-profile-gifts-baked-motion-design.md`), because its live
  orbit runs on the main thread while Core Animation plays the page. Android draws the page and the drops in the same
  frames, so the live orbit runs from the open's first frame: the bake's goal (the drops move from the start) holds
  without it.
- The drops are drawn at their size on screen each frame, so there is no fixed Metal surface scaled as a layer
  (`profileGiftDropSurface`).

## Later stages

- **The music**: the pulse from this peer's playing track (iOS's live beat analysis, `ProfileMusicAnalysis`,
  `ProfileMusicPulseSource`) into `ProfileGiftOrbitsView.pulseProvider`; the music island and its long-press playlist; the
  night club (`ProfileMusicClub`: the groove, the night's dim and neon, `ProfileGiftOrbitsView.night`).
- **The lens**: the backdrop refracted through each drop (`profileGiftLensMapFragment`).
- **The glints** on the action buttons, TalkBack's gift buttons.
