# Latent — for Android

A 1:1 Android port of [Latent](https://trylatent.co), the iOS focus camera.

> la·tent /ˈleɪ.tənt/ *adj.* — present and real, but hidden.
> Your work was always there. Latent makes it visible.

Press record and it films a battery- and storage-friendly timelapse of you doing
your work. Leave the app and the recording pauses. Switch apps and the clock
stops. Tag the session, and it becomes a number. The number becomes a streak.

## Download

Grab the latest signed APK straight from GitHub — built automatically by
[Actions](.github/workflows/apk.yml) on every push to `master`:

**[⬇ Latent-latest.apk](https://github.com/GuyOnWifi/blatent/releases/download/latest/Latent-latest.apk)**

Or pick a tagged build from [Releases](https://github.com/GuyOnWifi/blatent/releases).
Android 8+; allow "install unknown apps" for your browser/file manager when prompted.

## What's here

| Feature | Where |
| --- | --- |
| **Record** — focus camera, stopwatch / timer / pomodoro, dimming, clock stops when you leave | `app/src/main/java/com/blatant/latent/feature/record/`, `record/` |
| **Track** — every session saved (Room first, cloud second), tags, per-session privacy | `data/`, `feature/profile/` |
| **Numbers** — day/week/month/all-time, split by tag, calendar heatmap, weekly streak (25 min a day, 3 days a week) | `data/StatsRepository.kt`, `feature/profile/` |
| **Share** — friends feed, kudos, comments, nudges, live-now, study-group board | `feature/home/`, `feature/session/`, `feature/group/` |
| **Edit & post** — story-style editor: stickers, timers, trim, speed; export to Instagram / TikTok / Messages / Photos | `feature/edit/` |
| **Sign in** — Supabase auth, or stay local | `feature/welcome/`, `feature/settings/` |

## The shared backend

The social half interops with the iPhone app through the same Supabase at
`https://api.trylatent.co`. Put the anon key in `gradle.properties`
(`latent.supabaseKey=…`) or pass `-Platent.supabaseKey=…`; without it the app
still works end to end on-device and says so, politely.

## Observability

The iPhone build reports crashes to Sentry and product events to PostHog. The
Android port writes to the same two projects, with no extra SDKs: one small
`HttpURLConnection` poster each (`analytics/CrashReporter.kt`,
`analytics/Analytics.kt`). Both read their keys from `gradle.properties`
(`latent.sentryDsn`, `latent.posthogKey`, `latent.posthogHost`); blank values
disable reporting.

| What | Where it goes |
| --- | --- |
| Fatal uncaught exception | Sentry envelope → `…/api/4511717895634944/envelope/` (`level: fatal`) |
| `invite_shared`, `nudge_sent`, `survey shown`, `survey sent` | PostHog `POST /capture/` with an anonymous per-install `distinct_id` |

`CrashReporter.install()` is the app's `Thread.setDefaultUncaughtExceptionHandler`:
it posts on the crashing thread with a 3 s timeout, then forwards to the handler
that was there before (the platform one), so the process still dies normally.

supabase-kt logs its expected realtime failures at `E` — "Not connected to
websocket while trying to subscribe" and friends. Our social screens already
fall back to a 30 s poll in those cases, so `data/remote/QuietLogging.kt`
downgrades that known list to `W` and leaves real errors at `E`.

### Symbolicating a release crash

R8 produces a mapping file for every minified build. It lands at:

```
app/build/outputs/mapping/release/mapping.txt
```

and `keepReleaseMapping` also archives a copy at:

```
app/build/outputs/mapping/archive/latent-<versionName>-<versionCode>.txt
```

Keep that file for the exact `versionCode` that crashed. Retrace a stack with
`$ANDROID_HOME/cmdline-tools/latest/bin/retrace` (or upload the mapping to the
Sentry project); frame names in the report are minified until it is applied.

## Build

```sh
./gradlew :app:assembleDebug        # needs JDK 17 + Android SDK (compileSdk 37)
./gradlew :app:installDebug         # onto a connected device or emulator
```

`scripts/phone install` builds, runs the unit tests, installs and launches in one
call. It skips R8, so use `scripts/phone install --release` before shipping, for
performance numbers, and for changes that R8 rules could break. It refuses to
install while a session is recording.

`scripts/phone connect` finds the phone over USB, mDNS or, across a VPN, a port
scan of `LATENT_PHONE_HOST`. Per-machine paths go in `~/.config/latent/phone.env`.

Kotlin 2.3.21 · Jetpack Compose · Material 3 · CameraX · Room · supabase-kt ·
Media3 · Coil3 · DataStore. Dark-only, ink canvas `#0E0D0C`, one warm white,
one butter accent — the palette mirrors the iPhone app's `Theme.swift`.