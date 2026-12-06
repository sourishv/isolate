# Isolate

**A 75-second clutch game for an esports booth. Read the enemy sightlines, then win by taking every fight one at a time.**

**Play it:** https://sourishv.github.io/isolate/ (any desktop or tablet browser; mouse or touch)

**Demo video (2 min):** https://youtu.be/V_zbNV_lVlc (also in the repo: [docs/media/isolate-demo.mp4](docs/media/isolate-demo.mp4))

![Title screen](docs/img/01_title.png)

Isolate is an entry in Category 3 (Event Mini Game) of the Cloud9 x JetBrains "Sky's The Limit" hackathon. It was built in
Kotlin, and IntelliJ IDEA checks every change. [AI_SHOWCASE.md](AI_SHOWCASE.md) explains how an AI agent built it.

## The idea

Pros win a 1-vs-many "clutch" by never fighting two enemies at once. They take one angle, win that duel, then take the next.
Most visitors at a booth have never thought about this. Isolate teaches it in a minute, through play:

1. **Tap a letter to move there and peek.** You start out of sight, and the route to every letter stays out of every cone,
   so the only fight is the peek itself.
2. **Tap the enemy to shoot it.** An enemy aiming at you has a red ring: its aim closing in. Shoot before it closes or it
   shoots first. An enemy in sight but looking away is a free kill: no ring, and it can't shoot back.
3. **Read the odds before you go.** Red cones show where enemies aim, and every letter says what you'll face there: FREE,
   1v1, or 1v2 (a crossfire: two rings close at once). A letter with nobody left in sight is dimmed. Hover a letter to see
   its sightlines.

The very first fight waits for your first shot, so nobody dies before learning to shoot. After that the rings close for real,
a little faster each round. If you die, the game says why: "Caught in a crossfire at C", with the coach's route drawn along
the corridors ("A (free) → C (1v1)"), or "Too slow", when the letter was right but the shot came late.

| The first fight: tap the enemy to shoot | A crossfire: two enemies aim at the same letter |
|---|---|
| ![Duel](docs/img/03_duel.png) | ![Crossfire](docs/img/04_crossfire.png) |

| Caught in a crossfire? The coach shows the order that works | Results, with the lesson spelled out |
|---|---|
| ![Coach](docs/img/06_crossfire_coach.png) | ![Results](docs/img/07_results.png) |

## Built for a booth

- **Learn it in five seconds, play it in 75.** Three rules sit on the title screen. The first three rounds show a one-line
  tip, and difficulty ramps from round to round.
- **A fair leaderboard.** Everyone gets the same sites each day (the date seeds the level generator), so today's top 10
  compares like with like. Players enter three initials with a keyboard or with on-screen arrows.
- **It plays itself when nobody's there.** After 9 seconds idle, a demo runs the coach's plan with human-like reactions.
  One tap starts a game.
- **A booth monitor.** Open `?display=board` in a second window of the same browser and drag it to a big screen. It shows
  today's top 10 with the demo playing beside it, and announces each new score within half a second. No server is needed:
  both windows share the browser's local storage.
- **Walk-aways reset.** A game left alone for 30 seconds returns to the title screen.
- **Operator panel** (Ctrl+Shift+O, or tap the top-left corner 5 times): session length (45/60/75/90 s), sound on or off,
  daily or random sites, clear today's board, and download a CSV run log (time, score, rounds, clean reads, deaths,
  average reaction) for the booth team.
- **No accounts, no network, no tracking.** Everything stays in the browser's local storage. Every sound is synthesised
  with Web Audio, so there's no licensed music. All names and art are original.

![Operator panel](docs/img/10_operator.png)

## How the levels work

Each round is a generated "site": a 20×12 grid of walls, 2–4 enemies holding angles, and 3–6 peek spots.

- **Line of sight** is sampled along the segment between tile centres. Vision cones are drawn by casting rays, so what you
  see is what the game computes.
- **No coin flips.** A spot is used only if nudging either end of every sightline by about a fifth of a tile wouldn't change who
  sees whom. A spot near a wall corner or a cone edge never decides a round.
- **A solver** (Dijkstra over the set of enemies still alive) proves every site can be cleared without ever facing two guns
  at once, and finds the coach's plan: fewest enemies aiming at you, then fewest peeks.
- **Rounds must make you think.** From round 2, every site has at least one crossfire trap (two enemies are aimed at a
  shared tile on purpose), and no site can be cleared safely with a single peek.
- **No unfair starts.** No cone covers the spawn, and every letter can be reached without walking through a cone.
- **No hitches.** A site takes a few hundred generator attempts on average, so the next two sites are searched for 4 ms
  a frame while the current one is played, and the menus get the next game's first site ready. If a player is faster
  than the search, the "site clear" banner stays up with the clock stopped. The search is seeded, so the result is the
  same as building a site in one go.

The game logic is plain Kotlin in `src/commonMain`, shared by the browser build and the JVM tests.

## Run it yourself

Requirements: a JDK 21 (any vendor) and a modern browser. Node.js is needed only for the browser tests.

```
./gradlew site        # builds build/site/: index.html plus the compiled ES modules
./gradlew jvmTest     # game-logic tests: fairness of every level, solver, scoring, a full coached run
node tools/e2e.mjs    # plays the real page in headless Chrome with mouse and keyboard events; screenshots in build/e2e/
node tools/soak.mjs   # plays 100 booth sessions back to back: frame times, memory, idle resets, the leaderboard
```

Serve `build/site/` with any static web server (for example `python -m http.server -d build/site`) and open it.
Browsers don't load ES modules from `file://`. Press F11 for a full-screen kiosk.

**In IntelliJ IDEA:** open the folder and let it import the Gradle project. `tools/idea-check.ps1` runs the IDE's formatter and
inspections headless; it's the gate the agent ran after each change.

## Tech

- Kotlin Multiplatform 2.1, compiled to JavaScript ES modules with webpack off, so the build has no npm step and the site is
  about 300 KB.
- An HTML canvas at a 1920×1080 logical size, letterboxed to any screen. Pointer events handle mouse and touch.
- Web Audio for the sound effects.

## License

MIT. See [LICENSE](LICENSE).
