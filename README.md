# Panel launcher

An Android home-screen app that mixes **Folio's look** (frosted square boxes for the time
and date, a round-icon grid, and a tall pill-shaped dock down the right edge) with
**Niagara's glance features** (weather and "up next" from your calendar in one place, each
opening the right app, plus a day-by-day agenda view).

```
┌──────────────────────────────┬──────┐
│ ┌────────────┐ ┌────────────┐│ ┌──┐ │
│ │LOCAL TIME  │ │TUESDAY     ││ │☁ │ │  weather pill
│ │ 12:08      │ │ 15         ││ │12°│ │
│ │PM · Tue    │ │September   ││ └──┘ │
│ └────────────┘ └────────────┘│ ┌──┐ │
│ ┌───────────────────────────┐│ │◯ │ │
│ │UP NEXT        Agenda ›    ││ │◯ │ │  dock (up to 6)
│ │▍Team call · in 25 min     ││ │◯ │ │
│ └───────────────────────────┘│ │◯ │ │
│  ◯    ◯    ◯    ◯            │ └──┘ │
│  ◯    ◯    ◯    ◯   your apps│      │
│          ⚙  (🔍 Search)  ☰           │
└─────────────────────────────────────┘
```

## Why this works with banking apps

Panel is a normal launcher. It uses only the standard Android home-screen APIs (`LauncherApps`).
It does **not** use any of the things banking apps block:

| Not used | |
|---|---|
| Accessibility service | ✗ |
| Draw over other apps (overlays) | ✗ |
| Notification access / listener | ✗ (only if you opt in to full music controls) |
| Query all packages | ✗ |

The only permissions are:

- **Calendar (read)**: for *Up next* and the agenda. Optional.
- **Approximate location**: for local weather. Optional; you can type a city instead.
- **Notifications (send)**: only if you turn on the *Next event notification*. Optional.
- **Internet**: weather from [open-meteo.com](https://open-meteo.com) (free, no account, no key).

## Install

1. On your phone, open the repo's **Releases**, then **Latest build**, and download
   `Panel-launcher.apk`.
2. Open the file. Android will ask you to allow installs from your browser or Files app the
   first time. Allow it, then install.
3. Press Home. Android asks which home app to use: pick **Panel**, then *Always*.
   (Or go to Settings › Apps › Default apps › Home app.)

Every push to the repo rebuilds the APK (GitHub Actions, `.github/workflows/build.yml`).
Installing a newer build updates the app in place and keeps your layout.

## Using it

| Do this | To |
|---|---|
| Tap the **Local time** box | Open your clock/alarms app |
| Tap the **date** box | Open your calendar app |
| Tap the **weather** pill (top of the dock) | Open your weather app (Pixel Weather if installed) |
| Long-press the weather pill | Refresh the weather now |
| Tap **Up next** | Open the agenda, a ¾-height panel over the blurred home screen (drag the handle down to close) |
| Tap **Search** at the bottom | Open all apps with the keyboard up; press Enter to launch the top match |
| Tap **☰** at the bottom | Open all apps, A–Z |
| Tap an event | Open that event in your calendar app |
| Swipe left | Also opens all apps. The panel follows your finger, and a flick opens or closes it. Start away from the screen edge, because an edge swipe is Android's Back gesture |
| Long-press an app in the side panel | Add to home / add to dock / app info / uninstall |
| Long-press an app on the home grid and **drag** | Put it in any cell, gaps allowed (like the Pixel launcher) |
| Drag an app **onto another app** | Make a folder. Drag more apps onto it to add them |
| Tap a folder | Open it; tap its name to rename (e.g. "Finance"). Long-press an app inside to remove it |
| Long-press a folder | Move it, or *Ungroup* to put its apps back on the grid |
| Long-press an **empty spot** on the home grid | Wallpaper & style (Pixel's app), Panel wallpaper photo, Home settings |
| App panel › long-press › *Add to folder…* | Put an app straight into a folder, or start a new one (a new folder appears on the home screen, even with just that one app) |
| App panel › **Folders** | Your folders, listed under Recent; tap to open one there. Searching finds folders by name too |
| Long-press an app without moving | Menu: remove, add to dock, app info, uninstall |
| Long-press an app in the dock | Move up/down, remove, app info, uninstall |
| ⚙️ at the bottom (or in the app panel) | Settings |

The app panel shows your **5 most recent apps** at the top (Settings › *Recent apps at top
of app panel*). It counts launches made through Panel, so no usage-access permission is needed.

### Settings

- **Top section**: *Boxes* (Folio-style tiles) or *Glance* (Niagara-style large clock with the
  date, weather and next events as text).
- **Box style**: Glass, Light or Dark. Glass, labels and status-bar icons switch to dark
  text automatically on a light wallpaper (*Text on wallpaper*: Auto / Dark / White to
  override).
- **Time & date box numbers**: size, weight (Light to Black) and font. Big sizes shrink to fit.
- **Hide status bar on home screen**: Android can't hide just the clock, so this hides the
  whole bar on Panel's home screen only. Swipe down from the top to peek.
- **Dock**: right (Folio), left, or bottom. With the dock at the bottom, weather becomes a
  third box.
- **Grid**: 3 to 7 columns, icon size 70–130%. Rows scroll, so there are as many as you need.
- **Dock height**: slide the side dock anywhere from top to bottom. As it moves down, the
  weather pill above it grows (up to the size of the time and date boxes) and shows the
  conditions and place.
- **Up next calendars**: pick which calendars (e.g. personal and work, but not a shared
  family one) appear in Up next and Glance. The agenda still shows
  everything unless you turn on *Filter the agenda too*. *Show all-day events in Up next*
  hides things like birthdays and holidays from Up next.
- Show or hide the Up next box, icon roundness (round by default),
  app names on or off, which side the app panel slides from, next alarm on or off.
- Weather units, city (or device location), and which app the weather box opens.
- Which apps the clock and calendar open (defaults to the system ones).

### Panel 2.0 extras

- **Universal search** (app panel): apps, folders, a **calculator** (`12*7.5`, `15%`,
  `(3+4)^2`; tap to copy), **settings shortcuts** ("wifi", "battery", "bluetooth"…), and
  "Search Google / Play Store for…". Enter opens the top match or searches Google.
- **Smart suggestions**: learns which apps you open at which times of day (on the phone) and
  shows *Suggested for now* at the top of the app panel.
- **Rename and hide apps** from the long-press menu; hidden apps are listed in Settings.
- **Double-tap empty space**: torch, Google, Lens, apps, notifications or agenda.
- **Back up and restore** everything to a file (Settings › Backup).
- **Rolling clock digits**, **tilt parallax** (your Panel photo shifts and light
  glints across the glass), **live weather** (rain,
  snow, fog, storms over the wallpaper), an app panel **cascade**.
  All can be turned off in Settings.

### Context-aware home

- **Smart chips** under the top section, only when useful: *Rain in 20 min* (15-minute
  forecasts), *Navigate to…* / *Join meeting* for an event in the next hour (Meet, Zoom, Teams
  links), *Full by 22:40* while charging, *Headphones · play music*, *Open copied link*
  (checked without reading your clipboard), and *Torch on · turn off*.
- **Bedside mode**: charging between 9 pm and 7 am turns home into a dim amber nightstand
  clock with your alarm, tomorrow's first event and the weather. It drifts slightly to protect
  the screen and can keep the screen on. Tap to leave. If the phone locks while it's showing,
  it stays up over the lock screen; the phone stays locked underneath.
- **Living wallpaper**: your Panel photo warms at golden hour and dims and cools at night,
  following the real sunrise and sunset where you are.

- **Icons in wallpaper colours**: turns every app icon into two tones of your wallpaper's
  colour, so the whole home screen matches the photo.

### Living photo

Choose a Panel wallpaper photo and Panel separates the people (or main subject) from the
background, then fills in what was behind them. From back to front it draws the background, the
weather, then the people:

- rain falls *behind* them and splashes on their heads and shoulders; storms silhouette them
- snow slowly settles on them and on the bottom bar, and melts when it stops
- sun and moonlight cross them through the day, and tilting the phone shows real depth
- the live lock screen wallpaper has the same layers and light (splashes and settled snow are
  home only)

The split is made once per photo, on the phone, with Google's ML Kit (Google Play services
downloads the model). The photo isn't uploaded. Settings › *Try it on home* previews each kind
of weather.

### Day ring

In *Glance*, today is an arc around the clock from midnight to midnight: gold for daylight, a
segment per event in its calendar's colour, blue dots for rain, and the sun or moon for now.
Drag along it to look through the day; the clock, forecast, light and weather follow, then run
back to now.

### Opening and closing apps

The icon you tap grows to fill the screen while home blurs and sinks back, then the app fades in
over it. When you swipe home, Android asks Panel where the app's icon is and flies the real app
window into it (or into the folder it lives in), and a small wave runs out through the icons
around it. Settings › *App animations*: Off, Quick, Fluid or Cinematic. The speed of the closing
animation is set by Android. No special permission is involved.

### Lock screen

With Panel's live wallpaper on the lock screen, your photo sits in a **shape** (Flower, Circle,
Cookie, Clover, Arch or None) that springs in when the screen wakes. Unlocking opens it out until
it becomes the home screen, and the icons settle in. Settings › *Lock screen* previews it. Android
turns off its own lock screen photo effects for live wallpapers, so this is Panel's version.

Android doesn't let apps change the lock screen's clock, notifications or unlock, so Panel works
with the real one (Settings › *Lock screen*):

- **Live wallpaper**: your Panel photo on the real lock screen, with the same tilt, live rain
  and snow, and sunrise-to-night colouring as Panel's home screen. Choose a Panel photo first,
  then *Use Panel's live wallpaper*, and pick lock screen or both in Android's preview. After a
  restart, Android may show another wallpaper until you first unlock.
- **Weather & next event on it** (off by default): drawn on the live wallpaper only while the
  phone is locked. Also lets bedside mode show tomorrow's event while locked. Anyone holding
  your phone can read it.
- **Next event notification** (off by default): silent, from an hour before an event until ten
  minutes in, with a countdown and *Join* / *Navigate*. Swipe it away and it stays away for
  that event.

### Look & feel

- **Frosted glass**: boxes, dock, folders and the bottom bar blur the wallpaper behind them.
  Panel needs to see the wallpaper for this: choose it as the *Panel wallpaper photo* (you can
  also set it as the phone's wallpaper from there), or allow *All files access*, the only way
  Android shares the system wallpaper with apps. Otherwise a translucent gradient is used.
- **Long-press menus**: the app lifts, the rest of the screen blurs, and a rounded menu appears
  (Uninstall in red).
- **Icon look, no pack needed**: *Pastel* slider (softens every icon's colours, live),
  one consistent *Shape* (Rounded / Squircle / Circle), and *Soft backgrounds* (a gentle tint
  of each icon's own colour instead of stark white plates).
- **Icons**: Original, Pixel-style *Themed* (Material You colours, Android 13+), or any
  Nova/ADW-format **icon pack** from the Play Store.
- **Motion**: icons squish when pressed, apps open out of their icon, the home screen pushes
  away, and on return it springs back with the boxes, grid and dock cascading in. Folders open out of their icon.
- **Gestures**: swipe down anywhere for notifications, swipe up for the app panel. The home
  screen can stay portrait even with auto-rotate on.
- **Pixel font** (Google Sans) throughout, on by default.

### Widgets, Google search bar & status

- **Widgets**: long-press empty space › *Widgets* to browse every widget your apps offer
  (with previews). They stack under the boxes. Long-press one to make it taller or shorter,
  move it, or remove it. The first time, Android asks you to allow Panel to create widgets.
- **Bottom bar**: *Panel* (⚙ settings, hold for phone settings · **Google** search · Lens (camera)
  · apps; Search can be switched to search your apps instead), *Google search* (the Google app's own
  search bar widget, with AI Mode, Lens and voice as Google provides them), or *Hidden*.
- **Ring / vibrate / silent**: tap the bell in the status row to cycle Ring → Vibrate → Silent.
  On Pixels, Android turns an app's Silent request into **Do Not Disturb** (only the system
  volume panel can choose true "Mute"), so Panel tries a plain mute first and otherwise
  switches Do Not Disturb on and shows ⊖. Tapping again goes back to Ring. Do Not Disturb
  needs *Modes access*, which apps with notification access get automatically.
- **Battery, Wi-Fi & signal**: a small status row in the time box, under the Glance date, so you can hide the system status bar on the home screen.
- **Glance style**: clock size, weight, font, left or centred, and which details and how
  many events to show.

### App sheet & notifications (Niagara-style)

- **Long-press any app**, or in the app panel **swipe an app toward the middle of the screen**, to
  open its sheet over the blur: its notifications (tap to open, **Reply** inline, × to clear),
  its own **shortcuts** (e.g. WhatsApp chats, Maps "Navigate home"), then the usual actions.
- **Glow & whisper**: an app with something new glows softly in its own colour, and its name
  turns into who it's from ("Sarah · 2"). Without labels, or in the dock, a small count pill
  shows instead. Folders glow if anything inside does. App panel rows show a one-line preview.
- Shortcuts need no permission. Notifications need **notification access** (Settings ›
  Notifications), the same opt-in as full music controls. It's off by default, because some
  banking apps dislike it.

### Music (Spotify and others)

While music is playing, the Up next box gets an **Up next | ♫ Playing** toggle and switches to
the player by itself: album art, title, artist, previous / play-pause / next. The toggle
disappears about 10 minutes after the music stops. Glance shows a one-line player.

- **Spotify, no permissions** (default): in Spotify › Settings, turn on **Device broadcast
  status**. Album art comes from Spotify's public web link. Shuffle can't be controlled in this
  mode.
- **Full controls, any app** (optional): Settings › Music › *Full controls* asks for
  notification access. You get the app's own extra buttons (Spotify's shuffle, like and so on)
  and it works with YouTube Music, podcasts, etc. Panel never reads your notifications. Android
  may call this a "Restricted setting" for apps not from the Play Store: App info › ⋮ ›
  *Allow restricted settings*. If your bank objects, turn it off again.

## Stable versions

**v1.0-stable** is the commit titled "Panel 1.0 stable point". To keep it as a permanent
release you can always go back to:

1. On GitHub: **Releases › Draft a new release**.
2. *Choose a tag*: type `v1.0-stable` and pick *Create new tag*.
3. *Target*: choose the commit "Panel 1.0 stable point" (under *Recent commits*).
4. **Publish release**. The build runs by itself and attaches `Panel-launcher.apk` to it.

Installing a stable APK over a newer build keeps your layout.

## Signing key for updates

Android only installs an update signed with the same key as the version on your phone. Builds
read the key from two repository secrets (Settings › Secrets and variables › Actions):

- `PANEL_KEYSTORE_BASE64`: the output of `base64 -w0 your.keystore`
- `PANEL_KEYSTORE_PASSWORD`: its password (the key alias must be `panel`, with the same password)

Keep your own copy of both: GitHub never shows a secret again. Without them, builds fall back to
a key in the Actions cache, which GitHub deletes after a week without builds. If there is no key
at all, the build stops instead of making a new one that couldn't update your installed app.

## Building locally

Requires the Android SDK (API 35) and JDK 17:

```
./gradlew assembleDebug
```
