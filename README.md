# Latent — for Android

A 1:1 Android port of [Latent](https://trylatent.co), the iOS focus camera.

> la·tent /ˈleɪ.tənt/ *adj.* — present and real, but hidden.
> Your work was always there. Latent makes it visible.

Press record and it films a battery- and storage-friendly timelapse of you doing
your work. Leave the app and the recording pauses. Switch apps and the clock
stops. Tag the session, and it becomes a number. The number becomes a streak.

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

## Build

```sh
./gradlew :app:assembleDebug        # needs JDK 17 + Android SDK (compileSdk 37)
./gradlew :app:installDebug         # onto a connected device or emulator
```

Kotlin 2.3.21 · Jetpack Compose · Material 3 · CameraX · Room · supabase-kt ·
Media3 · Coil3 · DataStore. Dark-only, ink canvas `#0E0D0C`, one warm white,
one butter accent — the palette mirrors the iPhone app's `Theme.swift`.