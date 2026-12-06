## Inspiration
Every pro knows the rule for winning a 1-vs-many clutch: **never take two fights at once.** You clear one angle, win that duel,
then take the next. Most fans at a booth have never thought about it. We wanted a booth game that teaches that habit in a
minute and is fun enough that people queue to beat today's top score.

## What it does
**Isolate** is a 75-second, mouse- or touch-only game. You're the last player alive on a small tactical site.
- **Red cones** show where each enemy is aiming. Walls cut the cones, so one look tells you who covers what.
- **Tap a letter to peek from that spot.** Inside one cone, the fight is a fair 1v1. Outside every cone but in someone's
  view, it's a free kill on an enemy looking elsewhere. Inside two cones, it's a **crossfire**: two reaction rings close at
  once and you'll almost always be traded.
- **Tap each enemy before its ring closes.** Rings get faster every round, so you need to read the map *and* have quick
  hands.
- After each round, a **coach replay** draws the best order on the map ("B → A → C, one fight at a time"), so a player who
  got traded learns why.

The session ends on a results screen (sites cleared, clean reads, average reaction time, clutches won), then initials go on
**today's top 10**.

### Built for a booth
- **No tutorial needed.** Three rules sit on the title screen, the first three rounds show a one-line tip, and difficulty
  ramps every round.
- **A fair leaderboard.** Every player gets the same sites each day (the date seeds the level generator), so scores compare
  like with like. It's stored locally, with no Wi-Fi or accounts.
- **Attract mode.** When nobody is playing, a demo runs the coach's plan. One tap starts a game.
- **Clean resets.** A game left alone for 30 seconds returns to the title screen. Each game is a fresh state machine.
- **Operator panel** (Ctrl+Shift+O, or tap the top-left corner 5 times): session length, sound, daily or random sites, clear
  today's board, and download a CSV log of runs for the booth team.
- **Original everything.** The art is drawn in code and the sound is synthesised with Web Audio, with no third-party assets
  or music.

## How we built it
- **Kotlin Multiplatform** in **IntelliJ IDEA**. The game logic (level generator, line-of-sight, solver, state machine) is
  plain Kotlin in `commonMain`, compiled to the JVM for fast tests and to JavaScript ES modules for the browser. Webpack is
  off, so there's no npm step and the whole site is about 300 KB.
- **Fair levels by construction.** Each site is a 20×12 grid. A peek spot is used only if nudging either end of every
  sightline wouldn't change who sees whom, so a wall corner or the edge of a cone never decides a round. A Dijkstra solver
  over "which enemies are still alive" proves every site can be cleared without facing two guns at once, and gives the
  coach's plan.
- **An AI agent (Claude Code) wrote the code, with IntelliJ IDEA as its quality gate.** Run headless, IDEA's formatter and
  inspections checked every change, alongside JVM tests and an end-to-end test. That test plays the real page in headless
  Chrome with mouse and keyboard events and checks the game state. The full story is in
  [AI_SHOWCASE.md](https://github.com/sourishv/isolate/blob/main/AI_SHOWCASE.md).

## Challenges we ran into
- **A generator that couldn't finish.** The first version rejected whole maps and needed over 2,000 attempts per level, and
  some rounds never finished. Placing enemies first and keeping only spots with unambiguous sightlines brought that down to
  3–27 attempts.
- **The same levels on every machine.** A daily leaderboard is only fair if the browser builds exactly the levels the JVM
  tests check. A fingerprint test confirms the JVM and Chrome produce identical levels.
- **IDE inspections that silently checked nothing.** Run headless before the Gradle import, IntelliJ's inspections didn't
  analyse Kotlin at all. We caught that by feeding them a deliberately broken file, then fixed it with `idea.bat warmup`.

## Accomplishments that we're proud of
- A complete booth loop (attract → play → score → initials → leaderboard → reset) that a stranger can play with no
  explanation.
- It teaches a real competitive skill. The game is lost or won on reading sightlines, not only on raw aim.
- Every level is proven fair, and every change passed the IDE's inspections, the JVM tests and the browser test.

## What we learned
A booth game succeeds on the first five seconds: one sentence of rules, one tap to start, and instant feedback on what went
wrong. Showing the coach's order right after a trade turned failure into the most useful screen in the game.

## What's next for Isolate
- A booth "practice station" mode with the coach hints on every peek.
- More site shapes and a weekly "pro site" built with an esports coach.
