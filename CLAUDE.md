# Isolate: Cloud9 x JetBrains "Sky's The Limit" hackathon entry (Category 3, Event Mini Game)
A 75-second booth game: read the enemy vision cones and win the clutch by taking every fight one at a time.
Deadline 2027-01-12 11:00 PT (cloud9.devpost.com). The owner joins on Devpost and presses Submit; bots may not submit.
Status: SUBMITTED by the owner on 2026-12-06 (Devpost submission 1337679). Edits are allowed until the deadline; keep the
live site, repo, video (https://youtu.be/V_zbNV_lVlc) and Devpost text consistent. No commits after the deadline until
winners are announced.

- Rules that matter: built with a JetBrains tool (IntelliJ IDEA Community 2025.3 is installed); public repo with an
  open-source license shown in About; video under 3 minutes, public on YouTube, no third-party trademarks or music;
  original names and art (nothing from Riot games); a working demo link for judges.
- Stack: Kotlin Multiplatform 2.1.20. Game logic in `src/commonMain` (tested on the JVM via `src/commonTest`), browser
  front end in `src/jsMain` (canvas, Web Audio). Kotlin/JS emits ES modules; webpack is off, so no npm.
- JDK: `$env:JAVA_HOME = 'C:\Program Files\Android\Android Studio\jbr'` (any JDK 21).
- Build the site: `.\gradlew site` gives `build/site/` (index.html + .mjs), servable by any static host.
- Tests: `.\gradlew jvmTest`, then `node tools/e2e.mjs` (headless Chrome over the DevTools protocol, real clicks,
  screenshots in `build/e2e/`). Look at the screenshots too: the test can't judge layout or colour.
- Soak test: `node tools/soak.mjs` plays 100 booth sessions back to back (frame times, memory, idle resets, board
  timeouts). Run it after changes to the game loop, level generation or screen flow.
- Demo video: `node tools/record.mjs` (records `?record` mode frame by frame), then `tools/make_video.py` (Pillow and
  imageio-ffmpeg) builds `build/video/isolate-demo.mp4` with captions, cards and synthesised sound. Under 3 minutes.
- IntelliJ gate: `powershell -File tools\idea-check.ps1` (IDE formatter + inspections, headless). On a new machine run
  `idea.bat warmup --project-dir=<repo>` once first so the Gradle project is imported.
- Commit as `sourishv <15707178+sourishv@users.noreply.github.com>`. Never expose the owner's personal email.
- Keep AI use honest in all write-ups: Claude Code wrote the code; IntelliJ IDEA's formatter and inspections gate it.
