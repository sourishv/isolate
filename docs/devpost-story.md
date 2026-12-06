## Inspiration
Every pro knows the rule for winning a 1-vs-many clutch: **never take two fights at once.** You clear one angle, win that duel,
then take the next. Most fans at a booth have never thought about it. We wanted a booth game that teaches that habit in a
minute and is fun enough that people queue to beat today's top score.

## What it does
**Isolate** is a 75-second, mouse- or touch-only game. You're the last player alive on a small tactical site. There are two
steps, and the title screen says both:
1. **Tap a letter to move there and peek.** You start out of sight, and the route to every letter stays out of every cone,
   so the only fight is the peek.
2. **Tap the enemy to shoot it before its red ring closes.** The ring is the enemy's aim closing in on you.

The skill is choosing the order:
- **Red cones** show where each enemy is aiming. Walls cut the cones.
- **Every letter says what you'll face there:** **FREE** (the enemy in view is looking away: no ring, it never shoots back),
  **1v1** (one gun on you, a fair duel) or **1v2** (a crossfire: two rings close at once). Hovering a letter draws its
  sightlines.
- Take the free kills and 1v1s first, and a 1v2 letter becomes a 1v1. A 1v2 can still be won with fast hands, for a clutch
  bonus.
- Rings get faster every round, so you need to read the map *and* have quick hands.
- **Deaths say why.** "Caught in a crossfire at C" comes with the coach's route drawn along the real corridors ("A (free) →
  C (1v1), one fight at a time"). "Too slow" tells you to tap the enemy sooner.

The session ends on a results screen (sites cleared, clean reads, average reaction time, clutches won), then initials go on
**today's top 10**.

### Built for a booth
- **Taught in play.** The very first fight waits until you shoot, with "TAP!" over the enemy, so nobody dies before learning
  the controls. Every fight shows a one-line prompt, and the first rounds add a tip each.
- **A fair leaderboard.** Every player gets the same sites each day (the date seeds the level generator), so scores compare
  like with like. It's stored locally, with no Wi-Fi or accounts.
- **Attract mode.** When nobody is playing, a demo runs the coach's plan. One tap starts a game.
- **Clean resets.** A game, results screen or leaderboard left alone returns to the title screen.
- **Operator panel** (Ctrl+Shift+O, or tap the top-left corner 5 times): session length, sound, daily or random sites, clear
  today's board, and download a CSV log of runs for the booth team. A second screen can show `?display=board`, today's live
  top 10.
- **Original everything.** The art is drawn in code and the sound is synthesised with Web Audio, with no third-party assets
  or music.

## How we built it
- **Kotlin Multiplatform** in **IntelliJ IDEA**. The game logic (level generator, line of sight, solver, state machine) is
  plain Kotlin in `commonMain`, compiled to the JVM for fast tests and to JavaScript ES modules for the browser. Webpack is
  off, so there's no npm step and the whole site is about 300 KB.
- **Fair levels by construction.** Each site is a 20×12 grid. A letter is used only if nudging either end of every sightline
  wouldn't change who sees whom, so a wall corner or the edge of a cone never decides a round. A Dijkstra solver over "which
  enemies are still alive" proves every site can be cleared without facing two guns at once, and gives the coach's plan.
- **An AI agent (Claude Code) wrote the code, with IntelliJ IDEA as its quality gate.** Run headless, IDEA's formatter and
  inspections checked every change, alongside 14 JVM tests, a 14-check browser test that plays the real page in headless
  Chrome with mouse and keyboard events, and a soak test that plays 100 booth sessions back to back. The full story is in
  [AI_SHOWCASE.md](https://github.com/sourishv/isolate/blob/main/AI_SHOWCASE.md).

## Challenges we ran into
- **Passing tests, confused player.** The first time the owner played it, it made no sense to them: they tapped letters in
  order and never realised they had to shoot. That play-test also exposed real rule problems: an enemy looking away could
  still kill you, every death said "traded" without saying why, and routes crossed cones. We rebuilt the rules so what you
  see is what happens, and taught shooting in the first fight instead of in text.
- **A 2-second freeze.** The soak test found one frame that took 2.1 s between rounds, when a fast player outran the level
  search. Line of sight now walks the grid tiles a sightline crosses (exact, and about 11× cheaper), the search gets 4 ms a
  frame two sites ahead, and if a player still outruns it, the "site clear" banner waits with the clock stopped.
- **The same levels on every machine.** A daily leaderboard is only fair if the browser builds exactly the levels the JVM
  tests check. A fingerprint test confirms the JVM and Chrome produce identical levels.
- **IDE inspections that silently checked nothing.** Run headless before the Gradle import, IntelliJ's inspections didn't
  analyse Kotlin at all. We caught that by feeding them a deliberately broken file, then fixed it with `idea.bat warmup`.

## Accomplishments that we're proud of
- A complete booth loop (attract → play → score → initials → leaderboard → reset) that a stranger can play with no
  explanation.
- It teaches a real competitive skill. The game is lost or won on reading sightlines, not only on raw aim.
- Every level is proven fair, and every change passed the IDE's inspections, the JVM tests, the browser test and the soak test.

## What we learned
Tests prove the rules are consistent; only a person shows whether they make sense. A booth game succeeds on the first five
seconds, so the core action has to be taught by the game itself, and every loss has to say why.

## What's next for Isolate
- A booth "practice station" mode with the coach hints on every peek.
- More site shapes and a weekly "pro site" built with an esports coach.
