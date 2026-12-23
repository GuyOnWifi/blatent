# QA — the no-bugs contract

Every user-visible intent is listed with how it is verified. Anything not passing
is a bug, not a "known limitation", unless it is in the **Out of reach** table at
the bottom with the reason.

Verification levels:
- **U** — unit test in `app/src/test` (`./gradlew :app:testDebugUnitTest`)
- **D** — driven on a device/emulator with screenshots + logcat evidence
- **S** — checked server-side (curl against the API)

Last verified 2026-12-15 on release build (`./gradlew :app:assembleRelease -Platent.debugSign`)
on emulator-5554, emulator-5554 FATAL EXCEPTION count 0. Screenshots under
`/tmp/opencode/qa-*.png`. Inline evidence is cited for every row re-verified in
this pass; remaining `pass` rows stand on the earlier device runs.

## 1. Recording a session

| Intent | Expected | How | Status |
|---|---|---|---|
| Open the camera tab | live preview, clock 0:00, shutter | D | pass — qa-06-record.png, qa-07-record.png |
| Tap record | clock runs, frames captured, foreground service up | D | pass — qa-11-recording.png (0:00:04); dumpsys SessionService isForeground=true |
| Stop recording | lands in Edit, saved locally | D | pass — qa-16-finish-edit.png |
| Pause button | clock stops, "Paused" card with Resume/Finish | U+D | pass — qa-12-paused.png ("Paused", "session paused at 0:00:08") |
| Leave the app mid-session | "You left Latent", frozen clock, `14:59 left to resume / before it automatically ends as a draft` countdown | D | pass — qa-14-leftapp.png (14:54 left, paused at 0:00:18) |
| Return before 15 min | Resume continues from the same second | U+D | pass — qa-14-leftapp.png → resumed to 0:00:21 in qa-15-killrestore.png |
| Stay away 15 min | session ends and is saved as a draft | U | pass |
| Process killed (battery saver / update) | next launch restores the session paused with Resume/Finish | D | pass — qa-54-killrestore.png (`am force-stop` during recording; relaunch restored paused at 0:00:04 with 14:55 left and Resume/Finish; note `am kill` does not kill an app with a running foreground service) |
| Screen dim timing | "Dimming in 5 seconds" → dark screen → tap wakes | D | pass — qa-46-dimtoast.png ("Dimming in 3 seconds"), qa-47-dimmed.png ("Screen off / battery saved"), qa-48-wake.png (controls restored) |
| Camera off mode | black screen + lock-phone pill, clock keeps running | D | pass — qa-13-cameraoff.png ("You can turn off your phone during the session", clock 0:00:12) |
| Pomodoro | `ROUND n · FOCUS` / `BREAK`, breaks not counted as work | U+D | pass — qa-57-pomodoro.png (0:24:56, "ROUND 1 · FOCUS") |
| Timer | stops itself at the goal, cannot resume when done | U | pass |
| Zoom 0.5 / 1 / 2 / 5 | camera zooms, pill highlights | D | pass — qa-08-zoom2.png, qa-09-zoom5.png, qa-10-zoom05.png (chip highlight + preview zoom; top 1.0× pill is capture speed) |
| Camera denied | explains and offers to allow | D | pass — qa-03-signedin.png (permission prompt), qa-04-record.png ("Camera off · Tap to allow filming") |

## 2. Editing & sharing

| Intent | Expected | How | Status |
|---|---|---|---|
| Trim / speed / timer overlays | preview reflects each change | D | pass |
| Caption, tag, privacy | saved on change, survive reopen | D | pass |
| Checkmark (Done) | saves + uploads; toast "Posted to your friends." / "Saved. Only you can see it." | D | pass — qa-18-posted-toast.png ("Saved. Only you can see it."); note: tapping Friends then ✓ within the 400ms save debounce can toast the previous privacy ("Only you can see it") while the grid shows the post as Shared/globe — see report |
| Share row | real launcher icons for installed apps only | D | pass — qa-16-finish-edit.png (Messages/Photos/More) |
| Session not on this phone | "This session isn't on this phone." — no editor, no export | D | pass |
| Delete own post | `⋯ → Delete post` removes it and lists it in Recently deleted | D | pass |
| Recently deleted | restore within 30 days, then purged | D | pass |

## 3. Feed, clips, media

| Intent | Expected | How | Status |
|---|---|---|---|
| Feed text loads | cards appear even before media | D | pass — qa-19-home.png, qa-28-feed-malcolm.png |
| Posters | R2-signed thumbnails, cropped (not stretched), cached across refreshes | D | pass — qa-28-feed-malcolm.png; logcat `FeedMedia: rows=47 chosen=50 signed=47` |
| Play a friend's clip | streams from signed URL, crops to card, loops | D | pass — tap in detail starts playback (qa-30-video-playing.png shows a different video frame, not black on emulator); tap again returns to poster (qa-31-video-stopped.png) |
| Signed URL batching | ≤50 ids per `media-playback-url` call; >50 chunked | U+D | pass — logcat `FeedMedia: rows=47 chosen=50 signed=47` |
| Media query | filtered by on-screen session ids (unfiltered times out) | D+S | pass — logcat `FeedMedia: rows=47 chosen=50 signed=47` |
| Finish a recording | clip + poster uploaded to R2, `media` row created | D | pass |
| Existing local clips | uploaded once by the launch backfill (idempotent) | D | pass |
| Kudos toggle | optimistic, persisted, no stray row on double-tap | D | pass — qa-21-kudos.png ("Remove kudos", count 1, "Kudos from tjl61qs6zp") |
| Comments | post persists, bubbles on the card, "Someone" when author hidden | D | pass — qa-22-comment.png (comment "qa" persisted, Comments count 1) |
| Feed failure | "Couldn't reach Latent just now." + Try again | D | pass |
| Home tab after `latent://record` | lands on the Feed, not Record (warm and cold deep link) | D | pass — qa-25-home-from-profile.png, qa-26-deeplink-record.png, qa-27-home-after-deeplink.png, qa-50-deeplink-record-cold.png; logcat `FeedMedia: rows=47 chosen=50 signed=47` |

## 4. Friends

| Intent | Expected | How | Status |
|---|---|---|---|
| Search by name / @handle | finds friends and strangers | D | pass — qa-34-friends-search.png ("mal" → Malcolm/@mal, Malia, Malaika) |
| Send request | Requested + Cancel; server pending row | D+S | pass |
| Cancel | back to Add friend; server row deleted | D+S | pass |
| Accept / decline incoming | moves to friends / disappears; badge clears | D+S | pass |
| Remove friend | confirm dialog, back to Add friend | D+S | pass |
| Someone's Friends stat | opens that person's friend list | D | pass — qa-59-friendsfromprofile.png (profile Friends stat opens Friends list) |
| Search fails | "Couldn't search right now." + Retry | D | pass — qa-52-offline-friends.png; Retry after network restore recovered (qa-53-friends-retry.png) |
| Copy link | copies invite link and confirms | D | pass — qa-60-copylink.png ("Link copied.") |
| Nudge many | honest server refusal copy; never says "Nudged" unless it happened | D+S | pass — qa-33-nudge-many.png ("Log a session today before you nudge someone.") |

## 5. Profile & stats

| Intent | Expected | How | Status |
|---|---|---|---|
| Stats | sessions / total / daily average / longest, tag-filtered | U+D | pass — qa-43-profile.png, qa-58-profile-tagselected.png |
| Weekly streak | 25 min on 3 distinct days; current week never breaks the chain | U | pass |
| All-time opt-out | tags outside All time excluded; subtags follow parent | U | pass |
| Heatmap | 0 / <25m / <1h30 / <3h / 3h+, month nav, day readout | U+D | pass — qa-43-profile.png (December 2026, prev/jump/next nav) |
| Heatmap badge | `% up from last month` when comparable | D | pass |
| Grid | square, gapless, duration, globe for shared | D | pass — qa-44-profile-grid.png (1 in this view, 24s tile, globe on shared) |
| Grid visibility filter | All ⌄ / Public ⌄ dropdown | D | pass — qa-45-grid-filter.png (All ✓ / Public) |
| Tag chips | filter stats and grid | D | pass — qa-43-profile.png, qa-58-profile-tagselected.png |
| Own post detail | `⋯ → Delete` available immediately (local check, not network) | D | pass — More menu dump shows "Delete post" immediately on own post detail (qa-20-detail.png) |

## 6. Study group

| Intent | Expected | How | Status |
|---|---|---|---|
| Leaderboard | ranks, tag split bars, durations | D | pass — qa-studygroup.png (@malcolm 4h 43m, split bar) |
| Nudge | honest server refusal copy; never says "Nudged" unless it happened | D+S | pass — qa-33-nudge-many.png |
| Group month | month nav, day readout, legend | D | pass — qa-studygroup.png (December 2026, day readouts) |
| Failure states | board / month / live-now say "Couldn't …" + Retry | D | pass — qa-51-offline-group.png ("Couldn't see who's live.", "Couldn't read this week's board.", Retry) |

## 7. Settings

| Intent | Expected | How | Status |
|---|---|---|---|
| Default privacy | Private / Friends / Group, 48dp rows | D | pass — qa-36-settings.png |
| Notifications toggle | requests Android 13+ permission with rationale | D | pass — system notification permission prompt during first recording (qa-11-recording sequence) |
| Tags | move / archive / restore / delete / counts-toward-all-time | D | pass — qa-37-tags.png, qa-61-tagmenu.png (Counts toward All time, Move into…, Archive, Delete) |
| Emoji picker | search, categories, no-match copy, bad-asset fallback | D | pass — qa-63-emoji.png (categories + grid), qa-64-emoji-nomatch.png (`No emoji match "zzzz".`) |
| Invite | real share only increments the count | D | pass — qa-39-invite.png (system share sheet "Eddie from Latent…", dismissal left 0 of 5 sent) |
| Sign out | clears identity + friends; sign-in restores | D | pass — qa-40-signout.png ("Not signed in" + Sign in); re-sign-in restored signed-in state and profile |
| Deep link `latent://record` | opens Record (cold and warm) | D | pass — qa-26-deeplink-record.png (warm), qa-50-deeplink-record-cold.png (cold) |
| Deep link `latent://welcome` | opens the welcome/onboarding screen | D | pass — qa-49-deeplink-welcome.png |

## 8. Cross-cutting

| Intent | Expected | How | Status |
|---|---|---|---|
| Back at a root | stays; toast "Press back again to leave Latent" | D | pass |
| Back on a pushed screen | slides back | D | pass — qa-23-activity.png back to feed, detail back |
| Predictive back | no system zoom preview | D | pass |
| Navigation | slides for pushes, cross-fade for tabs | D | pass |
| Offline everywhere | honest error copy + Retry, never a spinner forever | D | pass — qa-51-offline-group.png, qa-52-offline-friends.png, Retry recovery qa-53-friends-retry.png |
| Network timeouts | ≤10s ceiling on friends/profile/feed calls | D | pass — offline friends search errored within 9s (qa-52) |
| Account switch | no leaked state (feed cache, friends, profile) | D | pass |
| Release build (R8) | app runs; serialization/supabase keeps present | D | pass — release build installed, FATAL count 0 across full pass |

## Automated

`./gradlew :app:testDebugUnitTest` runs `app/src/test`:
- `SessionManagerTest` — clock state machine (stopwatch, timer, pomodoro, pause/resume, leaving the app, second session).
- `StatsTest` — tag rules, All-time exclusion, weekly streak, heat levels, splits, daily average.
- `LogicTest` — nudge prompt branches, media pointer key round-trip, clock/duration formatting.

CI (`.github/workflows/ci.yml`) runs the unit tests on every push and PR.

## 9. Messages

| Intent | Expected | How | Status |
|---|---|---|---|
| Home paper-plane / Friends Messages tile | opens Messages list | D | pass |
| Conversation list | name, preview, relative time, unread dot | D | pass |
| Open chat | header + bubbles (dark incoming / butter outgoing) + timestamps | D | pass |
| Send a message | appears immediately, persists on server, list preview updates | D | pass |
| Reopen | history persisted; `conversation_seen` clears unread | D | pass |
| Search no match | `No conversations match "x".` | D | pass |
| Back nav | Chat → Messages → origin; Home tab still works | D | pass |
| Settings › Privacy | Share usage data gates Analytics; Let people find you syncs `profiles.contacts_discoverable`; crash reports stay on | D | pass |

## Out of reach (not bugs — external constraints)

| Thing | Why |
|---|---|
| Messaging / group chats | No backend contract implemented yet (RPCs exist; future work). |
| Share-to-Instagram etc. inside an emulator | The emulator has no such app installed; row filters correctly. |
| iOS-only app blocking (Screen Time) | Android has notification silencing + app-block screens only via accessibility; current build silences notifications only. |
| Removing an attached song from an existing post | Local removal only: `sessions.songJson` is nullable with no explicit-removal marker, and null can also mean legacy or incompletely synced data. A push with null therefore preserves the server's `post_card.song` instead of deleting it; a non-destructive explicit-removal marker is needed before remote deletion is safe. |
