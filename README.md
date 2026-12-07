# Poll Watch

An Android app that watches your Poll Everywhere page on the phone's screen and sounds an alarm when a poll opens.
It works the same way as Clash Coach: screen capture (MediaProjection), read-only.

**Allowed to tap.** Unlike Clash Coach, Poll Watch may tap in the Poll Everywhere app once you turn on its
accessibility service: to reload your class (the taps you teach it), and, if you turn it on, to put in an
emergency answer when a short poll would otherwise close before you get to it (the class accepts a random guess;
it's for attendance). It only taps in Poll Everywhere.
It has no access to other apps' files. The screen text is read on the phone, and nothing it reads leaves it: the internet
permission (1.6+) is used only by Check for update, to download new versions from GitHub.

## Use

1. Open Poll Watch and allow **Display over other apps** (for the floating button).
2. Optional: save your class link (e.g. `pollev.com/yourprof`). When watching starts, Poll Watch opens it in the
   Poll Everywhere app (never the website). Settings says whether the app was found and whether it takes the link.
3. Tap **Start watching**, then **Start** on Android's screen-capture prompt.
4. Have your class open in the Poll Everywhere app while no poll is open. Poll Watch learns that screen as
   "no poll" and the button turns green: **Watching**.
5. Leave the page on screen. While watching, the screen stays on (lower the brightness to save battery).
6. When a poll opens, the phone rings and the button flashes red: alarm + vibrate, vibrate only, or alarm only
   (the alarm uses the alarm volume, so it rings on silent too). Tap the button to silence; it stops by itself after
   a minute. The notification also has **Silence** and **Stop**.

For polls with very little time, turn on **Fast alarm** and, if you like, **Emergency answer**.

## Emergency answer (off by default)

If you haven't silenced the alarm after a few seconds (1–20, default 5), Poll Watch taps a random answer choice
on a multiple-choice poll, then Submit if the poll has one, so you're counted before it closes. Change it with the
trash icon when you get there. It does nothing on a typed (open-ended) question, or if it can't tell which rows are
the choices (2–12 rows lined up the same, not buttons like Home, Submit or Skip). Silencing the alarm in time cancels
it. What it picked shows on the button's menu, as a message, and in the log (`emergency pick`). Needs the reload taps
accessibility service on.

## The floating button

| Button | Meaning |
|---|---|
| ▶ Start Poll Watch (grey) | Not watching. Tap to start. |
| Open Poll Everywhere (yellow dot) | Watching, but the Poll Everywhere page hasn't been seen yet. |
| Watching (green) | Armed: waiting for a poll. |
| Not on screen (orange dot) | Another app is in front: nothing will ring until the page is back. |
| Poll open (purple) | A poll is up (it already rang). The count is how many alarms so far. |
| POLL! Tap to silence (flashing red) | The alarm is ringing. |

Tap while watching (or long-press any time) for the menu:
- **This screen has no poll**: re-learns the current screen as the waiting screen. Use it if it learned the wrong screen.
- **Teach reload taps**: then, in Poll Everywhere, tap Home and your class. It saves 5 s after your last tap
  (up to 4 taps). Needs the accessibility service on.
- **Reload class page now**: the same reload as every 30 s, right away (to check it works).
- **Switch to vibrate only** / **Switch to alarm + vibrate**: for when the room goes quiet.
- **Test alarm** (4 seconds).
- **Stop watching**, **Settings**, **Close**.

Drag the button to move it. Its own area is blacked out before the screen is read.

## How it decides

Every 1.5 s it reads the text on screen (a still screen counts as the same frame again):

- **Learning:** the first screen that mentions pollev / Poll Everywhere, or shows a waiting message
  ("Waiting for …", "presentation to begin", …), is the "no poll" screen. Its header lines (presenter's name,
  the pollev.com address) become anchors that say the page is still on screen.
- **A poll** is the waiting message gone and new words on screen: at least 2 new words plus a poll word
  (Submit, Respond, Skip, Vote, Select, Answer, …), or at least 4 new words making up 30% of the screen.
  It must be seen on two looks in a row (about 3 s), so one odd frame doesn't ring. With **Fast alarm** it looks
  every 0.75 s and rings on the first look (about 1 s), at the cost of more false alarms.
- **Poll closed:** the waiting message comes back (two looks), and it re-arms.
- **New question:** with *Ring again for each new question* on, a screen where at least half the words (6 or more)
  are new rings again.
- **Another app:** nothing rings. With the accessibility service on, "on screen" simply means the Poll Everywhere
  app is the app in front (a poll screen in the app can share no text with the waiting screen). Without it, the
  text decides: anchors, Poll Everywhere words, the waiting message, or a poll word right after the page was seen.
- Poll Watch's own settings screen is never read (it mentions Poll Everywhere itself).
- **Reload every 30 s** (optional): repeats the taught taps, 1.5 s apart, finding each thing by its text (your
  class's name) and falling back to where it was. Without taught taps it opens your class link in the app instead,
  if the app takes it. Only while armed with Poll Everywhere already in front, so it never reloads over an open poll
  or taps in another app. Nothing is decided for a few seconds during a reload, so the app's home screen can't ring.

## Turning on the taps

Settings → Accessibility → Installed apps → **Poll Watch reload taps** → on. Because the APK wasn't installed from
the Play Store, Android may say it's a restricted setting: open Poll Watch's App info → ⋮ → **Allow restricted
settings**, then turn it on. Settings in Poll Watch shows whether it's on and which taps are saved.

## Settings

- Poll Everywhere link (optional)
- When a poll opens: Alarm + vibrate, Vibrate only, or Alarm only
- Ring again for each new question
- Fast alarm (about 1 s instead of 3; more false alarms)
- Emergency answer, and how many seconds to wait for you first
- Reload your class every 30 s (only while no poll is up), with the taught taps listed and a Forget taps button
- Keep a log on the phone (for tuning)

## Log (for tuning)

With the log on, each session writes `Android/data/com.pollwatch/files/log/<time>/`:
- `log.jsonl`: every change in what was read (each line with its position), the phase, and why;
- `poll_<ms>.jpg` at each alarm and `learned_<ms>.jpg` when a screen is learned by hand.

The last 10 sessions are kept. Pull them with:

```
adb pull /sdcard/Android/data/com.pollwatch/files/log
```

## Build

```
set JAVA_HOME=%USERPROFILE%\Android\jdk-17
%USERPROFILE%\Android\gradle-8.9\bin\gradle.bat --no-daemon -q assembleDebug "-Pkotlin.compiler.execution.strategy=in-process"
```

For a small APK to download straight onto the phone (about 3 MB, shrunk by R8, signed with the same debug key so
it updates an adb install), build `assembleRelease` instead and copy `app\build\outputs\apk\release\app-release.apk`
to `PollWatch.apk`. Or install over Wireless debugging with `adb install -r PollWatch.apk`.

The text reader comes from Google Play services (downloaded once when the app is installed), which keeps the APK small.

## Updates

The app's **Check for update** button (bottom of the main screen) asks GitHub for the latest release of
[aarianselby2000/poll-watch](https://github.com/aarianselby2000/poll-watch/releases), tagged `b<versionCode>` with `PollWatch.apk` attached. If its build number
is higher than the installed one, it downloads it and opens Android's installer (the first time, Android asks to allow
"Install unknown apps" for this app). Every build is signed with the same debug key, so it installs over the old one.

To publish a version: raise `versionCode` and `versionName` in `app/build.gradle`, build, copy the APK to `PollWatch.apk`, then
`gh release create b<versionCode> PollWatch.apk --repo aarianselby2000/poll-watch --title <versionName> --notes "<what changed>"`.

## Versions

- 1.8: emergency answer fixed to fire whenever the alarm is still ringing (it also needed the detector to still say "poll", and did nothing silently otherwise); it finds the Poll Everywhere window among all windows, falls back to the choice texts when the rows aren't marked tappable, and always says what happened. Menu: "Try emergency answer now". Settings: "Share log" zips the last 2 sessions and the pick records (`pick_*.txt`: what was on screen).
- 1.7: the screen dims to its lowest brightness after 30 s of watching with no poll, and brightens when a poll opens (setting; tap the button to brighten).
- 1.6: Check for update from GitHub releases (adds the internet permission, used only for that).
- 1.5: fix "Not on screen" when a poll opens in the app: the app in front decides (accessibility service).
- 1.4: emergency answer: a random multiple-choice pick if the alarm isn't silenced in time (off by default).
- 1.3: allowed to tap: reload by repeating taught taps in Poll Everywhere (accessibility service, teach mode).
- 1.2: opens and reloads your class in the Poll Everywhere app instead of the browser; "Reload class page now".
- 1.1: vibrate-only choice (also in the button's menu), fast alarm, reload every 30 s.
- 1.0: first version.
