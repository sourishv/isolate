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
  crossfire on purpose, lets the clock run out, enters initials and opens the operator panel, saving screenshots on the way.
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
  The test compares a fingerprint of the level built on the JVM with the one built in Chrome. Both give `-1526663628`. The
  seeded generator uses 32-bit integer arithmetic that Kotlin/JS reproduces exactly.

## What the screenshots caught

- In demo mode, the "DEMO" caption sat on top of the game's "SITE CLEAR · CLEAN READ" banner. Demo mode now hides the
  in-game banners and puts its caption in the header.
- On the title screen, the faint background map showed letters and enemies through the instructions. It now fades from
  solid behind the text to visible behind the leaderboard.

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
