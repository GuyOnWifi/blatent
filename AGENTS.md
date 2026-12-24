# Working on Latent with coding agents

These rules exist because past agent runs left a 16 GB laptop short of RAM and
spent more time waiting than building.

## Builds

- **One Gradle build at a time on the machine.** With several agents, agents edit
  and one integrator builds. Give agents separate files in one shared working
  copy rather than a clone and a build each.
- **Check with debug, ship with release.** While iterating, run only
  `./gradlew :app:testDebugUnitTest`. Run `:app:assembleRelease` (R8) once per
  batch, right before installing or publishing. Asking for both every time
  compiles the app twice.
- **Keep the daemon warm.** Don't add `--no-daemon`, `--no-configuration-cache` or
  a routine `--stop`: each makes the next build start cold. Stop a daemon only to
  free memory now, and only one you started.
- **Keep the SDK and `GRADLE_USER_HOME` out of `/tmp`.** macOS deletes files there
  that have not been used for a few days, which breaks builds with errors like
  `ClassNotFoundException: GradleWorkerMain`.

## Worktrees

- Reuse one or two long-lived worktrees. A fresh clone per fix pays for a full
  compile and leaves its `build/` folder behind.
- Remove a worktree when its branch has merged (`git worktree remove`).

## Waiting and context

- Run a build as one blocking command and print only the result and the errors.
  Don't poll it: every poll resends the whole conversation.
  Use `scripts/phone` for builds and installs if it exists.
- Start a new thread for a new task instead of growing one long one.
- The largest sources (`CameraRecorder.kt`, `SocialComponents.kt`,
  `SocialRepository.kt`) are over 1,500 lines. Search first, then read the range
  you need.
- Give every background agent a wall-clock limit. After two provider timeouts in a
  row, stop it and report instead of retrying.
- Judge whether an agent has finished by its recorded result, not by whether its
  process is still alive.
