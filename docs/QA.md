# QA — the no-bugs contract

Every user-visible intent is listed with how it is verified. Anything not passing
is a bug, not a "known limitation", unless it is in the **Out of reach** table at
the bottom with the reason.

Verification levels:
- **U** — unit test in `app/src/test` (`./gradlew :app:testDebugUnitTest`)
- **D** — driven on a device/emulator with screenshots + logcat evidence
- **S** — checked server-side (curl against the API)

## 1. Recording a session

| Intent | Expected | How | Status |
|---|---|---|---|
| Open the camera tab | live preview, clock 0:00, shutter | D | pass |
| Tap record | clock runs, frames captured, foreground service up | D | pass |
| Stop recording | lands in Edit, saved locally | D | pass |
| Pause button | clock stops, "Paused" card with Resume/Finish | U+D | pass |
| Leave the app mid-session | "You left Latent", frozen clock, `14:59 left to resume / before it automatically ends as a draft` countdown | D | pass |
| Return before 15 min | Resume continues from the same second | U+D | pass |
| Stay away 15 min | session ends and is saved as a draft | U | pass |
| Process killed (battery saver / update) | next launch restores the session paused with Resume/Finish | D | pass |
| Screen dim timing | "Dimming in 5 seconds" → dark screen → tap wakes | D | pass |
| Camera off mode | black screen + lock-phone pill, clock keeps running | D | (record agent) |
| Pomodoro | `ROUND n · FOCUS` / `BREAK`, breaks not counted as work | U | pass |
| Timer | stops itself at the goal, cannot resume when done | U | pass |
| Zoom 0.5 / 1 / 2 / 5 | camera zooms, pill highlights | D | (record agent) |
| Camera denied | explains and offers to allow | D | pass |

## 2. Editing & sharing

| Intent | Expected | How | Status |
|---|---|---|---|
| Trim / speed / timer overlays | preview reflects each change | D | pass |
| Caption, tag, privacy | saved on change, survive reopen | D | pass |
| Checkmark (Done) | saves + uploads; toast "Posted to your friends." / "Saved. Only you can see it." | D | pass |
| Share row | real launcher icons for installed apps only | D | pass |
| Session not on this phone | "This session isn't on this phone." — no editor, no export | D | pass |
| Delete own post | `⋯ → Delete post` removes it and lists it in Recently deleted | D | pass |
| Recently deleted | restore within 30 days, then purged | D | pass |

## 3. Feed, clips, media

| Intent | Expected | How | Status |
|---|---|---|---|
| Feed text loads | cards appear even before media | D | pass |
| Posters | R2-signed thumbnails, cropped (not stretched), cached across refreshes | D | pass |
| Play a friend's clip | streams from signed URL, crops to card, loops | D | pass |
| Signed URL batching | ≤50 ids per `media-playback-url` call; >50 chunked | U+D | pass |
| Media query | filtered by on-screen session ids (unfiltered times out) | D+S | pass |
| Finish a recording | clip + poster uploaded to R2, `media` row created | D | pass |
| Existing local clips | uploaded once by the launch backfill (idempotent) | D | pass |
| Kudos toggle | optimistic, persisted, no stray row on double-tap | D | pass |
| Comments | post persists, bubbles on the card, "Someone" when author hidden | D | pass |
| Feed failure | "Couldn't reach Latent just now." + Try again | D | pass |

## 4. Friends

| Intent | Expected | How | Status |
|---|---|---|---|
| Search by name / @handle | finds friends and strangers | D | pass |
| Send request | Requested + Cancel; server pending row | D+S | pass |
| Cancel | back to Add friend; server row deleted | D+S | pass |
| Accept / decline incoming | moves to friends / disappears; badge clears | D+S | pass |
| Remove friend | confirm dialog, back to Add friend | D+S | pass |
| Someone's Friends stat | opens that person's friend list | D | pass |
| Search fails | "Couldn't search right now." + Retry | D | pass |

## 5. Profile & stats

| Intent | Expected | How | Status |
|---|---|---|---|
| Stats | sessions / total / daily average / longest, tag-filtered | U+D | pass |
| Weekly streak | 25 min on 3 distinct days; current week never breaks the chain | U | pass |
| All-time opt-out | tags outside All time excluded; subtags follow parent | U | pass |
| Heatmap | 0 / <25m / <1h30 / <3h / 3h+, month nav, day readout | U+D | pass |
| Heatmap badge | `% up from last month` when comparable | D | pass |
| Grid | square, gapless, duration, globe for shared | D | pass |
| Tag chips | filter stats and grid | D | pass |
| Own post detail | `⋯ → Delete` available immediately (local check, not network) | D | pass |

## 6. Study group

| Intent | Expected | How | Status |
|---|---|---|---|
| Leaderboard | ranks, tag split bars, durations | D | pass |
| Nudge | honest server refusal copy; never says "Nudged" unless it happened | D+S | pass |
| Group month | month nav, day readout, legend | D | pass |
| Failure states | board / month / live-now say "Couldn't …" + Retry | D | pass |

## 7. Settings

| Intent | Expected | How | Status |
|---|---|---|---|
| Default privacy | Private / Friends / Group, 48dp rows | D | pass |
| Notifications toggle | requests Android 13+ permission with rationale | D | pass |
| Tags | move / archive / restore / delete / counts-toward-all-time | D | pass |
| Emoji picker | search, categories, no-match copy, bad-asset fallback | D | pass |
| Invite | real share only increments the count | D | pass |
| Sign out | clears identity + friends; sign-in restores | D | pass |
| Deep link `latent://record` | opens Record (cold and warm) | D | pass |

## 8. Cross-cutting

| Intent | Expected | How | Status |
|---|---|---|---|
| Back at a root | stays; toast "Press back again to leave Latent" | D | pass |
| Back on a pushed screen | slides back | D | pass |
| Predictive back | no system zoom preview | D | pass |
| Navigation | slides for pushes, cross-fade for tabs | D | pass |
| Offline everywhere | honest error copy + Retry, never a spinner forever | D | pass |
| Network timeouts | ≤10s ceiling on friends/profile/feed calls | D | pass |
| Account switch | no leaked state (feed cache, friends, profile) | D | pass |
| Release build (R8) | app runs; serialization/supabase keeps present | D | pass |

## Automated

`./gradlew :app:testDebugUnitTest` runs `app/src/test`:
- `SessionManagerTest` — clock state machine (stopwatch, timer, pomodoro, pause/resume, leaving the app, second session).
- `StatsTest` — tag rules, All-time exclusion, weekly streak, heat levels, splits, daily average.
- `LogicTest` — nudge prompt branches, media pointer key round-trip, clock/duration formatting.

CI (`.github/workflows/ci.yml`) runs the unit tests on every push and PR.

## Out of reach (not bugs — external constraints)

| Thing | Why |
|---|---|
| Messaging / group chats | No backend contract implemented yet (RPCs exist; future work). |
| Share-to-Instagram etc. inside an emulator | The emulator has no such app installed; row filters correctly. |
| iOS-only app blocking (Screen Time) | Android has notification silencing + app-block screens only via accessibility; current build silences notifications only. |
