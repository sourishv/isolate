# How an AI agent built Isolate, with IntelliJ IDEA as its quality gate

Isolate was written by an AI coding agent, **Claude Code** (Anthropic, model Claude Opus 5.5), working in a terminal on a
Windows PC. **IntelliJ IDEA Community 2025.3** was part of the agent's loop. The agent ran the IDE headless: its Kotlin
formatter and code inspections were a gate that every change had to pass, next to the tests. The human owner chose the
hackathon, approved installing the IDE and publishing the repo, and submits the entry. This page describes what the agent
did, what went wrong, and how the tools caught it.

## The loop

```
plan ─► write Kotlin ─► JVM tests ─► IntelliJ gate ─► build site ─► browser test ─► read screenshots ─► fix
                          (fast)     format.bat +      (Gradle)     headless Chrome   (the agent looks at
                                     inspect.bat                    real clicks       every PNG)
```

- **Logic in `commonMain`.** The game rules, level generator, solver and state machine are plain Kotlin with no browser code.
  The agent could test them on the JVM in seconds, and the browser build uses exactly the same code.
- **JVM tests** (`src/commonTest`) check every generated level for seeds 1–40 and rounds 1–10: a fair plan exists, the
  promised crossfire traps are there, and line of sight is symmetric. A coached autopilot then plays 20 full sessions: with
  330 ms reactions it must never die.
- **The IntelliJ gate** (`tools/idea-check.ps1`) reformats the sources with the IDE's Kotlin code style, runs the IDE's
  inspections, and fails on any warning.
- **The browser test** (`tools/e2e.mjs`) serves the built site and starts headless Chrome. It talks to Chrome over the
  DevTools protocol, sending real mouse and keyboard events. It plays rounds by the solver's plan, walks into a
  crossfire on purpose (and checks the game says so), checks that the first fight waits for the first shot, lets the clock run out, enters initials and opens the operator panel, saving screenshots on the way.
- **Screenshot review.** Tests can't see layout or colour, so the agent opened every screenshot and fixed what looked wrong.

## What the IDE caught

**Formatting.** On its first run, IntelliJ's command-line formatter reported 10 of 11 Kotlin files as "Needs reformatting".
The agent applied the IDE's Kotlin style and kept the formatter in the gate from then on.

**A silent gap, found by testing the tool itself.** The first inspection run reported no Kotlin problems at all. The agent
didn't trust a clean result from a brand-new setup. It wrote a throwaway file with a deliberate unused variable, a stray
semicolon and a pointless `var`, and ran the inspections again. Still nothing: without the Gradle project imported, the IDE
wasn't analysing Kotlin at all. Running `idea.bat warmup --project-dir=...` imported the Gradle project headlessly
(2 minutes 43 seconds). After that, the probe file was caught (UnusedVariable, RedundantSemicolon and more), and the gate
was worth trusting.

**The real findings: 24 problems on the first real run.** The agent fixed these:
- 5 redundant semicolons.
- `CanBeParameter`: `sessionMs` was a property that only the constructor used.
- `SameReturnValue`: a getter that always returned 1700. It's now a constructor parameter with a default, so a future
  difficulty curve can tune it.
- An unused drawing helper, removed.
- An unused-variable warning in the sound code. The variable was read only inside a `js("...")` string, which the IDE can't
  see. The agent rewrote the code so it no longer depends on that trick.
- `HtmlUnknownTarget`: `index.html` loads `isolate.mjs`, which only exists after the build. It's suppressed with a comment
  saying why.

The rest were false positives, and the agent recorded why in the inspection profile instead of hiding them:
- `unused` and `UnnecessaryModuleDependencyInspection`: the headless import doesn't link the browser source set to the
  common one, so every event field the browser reads looked unused. The JVM and browser builds still check these.
- `GrazieStyle`: British or American spelling in comments.

The final run: **"IDEA inspections: clean"**.

## What the tests caught

- **A generator that couldn't finish.** The first level generator rejected whole maps. With 5 enemies it gave up after
  20,000 attempts ("no level for seed 1 round 7"). Capping sites at 4 enemies helped readability (a booth player has
  seconds to read the map), but round 5 still failed. The agent measured instead of guessing: 144 attempts per level in
  round 1, 2,368 in round 3. It redesigned the generator to place enemies first, keep only peek spots whose sightlines are
  unambiguous, and choose the set of spots from those. That dropped the cost to **3–27 attempts per level**.
- **A results screen that never appeared.** Every JVM test passed, but the browser test timed out waiting for the results
  screen. The state machine returned early once the game was over, before advancing its phase timer, so the "show results
  after 1.5 s" check never fired. It was a one-line fix, and the JVM tests could not have caught it.
- **The same levels on both platforms.** The daily leaderboard is fair only if every booth machine builds identical levels.
  The test compares a fingerprint of the level built on the JVM with the one built in Chrome. Both give `-1451670706`. The
  seeded generator uses 32-bit integer arithmetic that Kotlin/JS reproduces exactly.

## What the screenshots caught

- In demo mode, the "DEMO" caption sat on top of the game's "SITE CLEAR · CLEAN READ" banner. Demo mode now hides the
  in-game banners and puts its caption in the header.
- On the title screen, the faint background map showed letters and enemies through the instructions. It now fades from
  solid behind the text to visible behind the leaderboard.

## What a human play-test caught

Every test passed, yet the first time the owner played Isolate, it didn't make sense to them. Their notes: every letter looked
watched, the suggested order looked random, and even the right letter ended in "traded". Then the root cause: they hadn't
realised they had to shoot. They thought the game was about choosing the right order of letters.

The agent went back through the rules with those notes and found real logic problems the tests had been written around:

- **A free kill could kill you.** An enemy looking away still had a hidden 1.7-second timer: if you didn't shoot it, it shot
  you, right after the game said "FREE KILL". Now an enemy shoots only if it's aiming at you, and a free kill has no ring.
  A new test stands at a free-kill letter for ten seconds and checks that nothing happens.
- **Every death said "TRADED".** That word was wrong (a trade is a teammate avenging you) and it never said why. Now it's
  "Caught in a crossfire at C" with the coach's route, or "Too slow" with how to shoot in time.
- **The danger was invisible.** Each letter now shows what you'll face there (FREE, 1v1 or 1v2), dims when nobody is left in
  sight, and shows its sightlines on hover. The cones are narrower, so a glance shows which letters are covered.
- **Walking through cones went unpunished.** The spawn could sit inside a cone, and routes crossed them. The generator now
  keeps the spawn out of sight and keeps a route to every letter that crosses no cone. The coach's plan follows the real
  corridors instead of straight lines through walls.
- **Shooting was never taught.** The first fight now waits for the first shot, with "TAP!" over the enemy and a prompt
  saying the ring is its aim closing in. Every fight shows what to do, and the title screen opens with the two steps.

The stricter rules made levels harder to find: round 10 needed 2,600 attempts. The agent counted why attempts failed
(too few usable letters, then no crossfire letter chosen) and changed what it chose: two enemies are now aimed at a shared
tile on purpose, and the crossfire letter is picked first. To keep every frame smooth anyway, the next site is searched
a little per frame while the current one is played. A test checks that searching in slices gives the same level as
building it in one go.

## What the soak test caught

`tools/soak.mjs` plays 100 booth sessions back to back in headless Chrome: a bot taps through the title, the game,
results, initials and the board, sometimes walks away mid-game, and the script measures every frame and the memory.

- **A stuck bot, not a stuck booth.** The first runs stalled on the results screen. The game was fine: the screen returns
  to the title after 30 seconds without input. The bot tapped the middle of the screen, which only hits a button while
  your score makes the top 10. Once the board was full, it tapped the gap between two buttons forever, and every tap
  reset the timer. The bot now presses real buttons and sometimes walks away, and a new check confirms the results
  screen times out.
- **A 2-second freeze.** With the bot unstuck, a frame-by-frame probe found one frame that took 2.1 seconds, between two
  rounds: the bot cleared rounds faster than the next site was found, so the game built it all at once. The agent
  measured the generator on the JVM: about 350 attempts per site on average and up to about 2,500, at 1.6 ms each,
  nearly all of it in line-of-sight checks that sampled each sightline 24 times per tile. Line of sight now walks the
  tiles a line crosses, which is exact and made an attempt about 11 times cheaper (0.14 ms). The search now gets a
  time budget of 4 ms a frame instead of a fixed number of attempts, looks two sites ahead, and the menus get the next
  game's first site ready. If a player still outruns it, the "site clear" banner stays up with the clock stopped.
  The worst frame in 100 sessions went from 2.1 s to a single outlier of 0.1–0.35 s in headless Chrome (no GPU,
  software drawing); 99% of frames
  take under 5 ms.

## Choices made for the tools

- **No npm and no webpack.** Kotlin/JS emits ES modules directly, and a Gradle `site` task copies them next to
  `index.html`. That gives fewer moving parts and a reproducible build: the whole site is about 300 KB.
- **A test hook.** The page exposes `window.isolate.state()`, a JSON snapshot of the screen, phase,
  score, spots, enemies, the coach's plan and the traps. The browser test reads it to know where to click and what to
  expect.
- **`.idea` is committed**: the inspection profile and the Gradle import settings. Anyone opening the project in IntelliJ
  IDEA gets the same checks the agent ran.

## Honest limits

- Every line of Kotlin was written by the agent. The IDE formatted and inspected it, and IntelliJ's AI features (AI
  Assistant, Junie) weren't used.
- The agent ran the IDE headless. A person can open the same project in the IDE's window, and the committed `.idea` files
  make it behave the same way.
- The game was tested in Chrome on Windows at 1920×1080. Touch input uses standard pointer events but wasn't tested on a
  real touchscreen.
