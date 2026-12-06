// Soak test: a booth day compressed into minutes. A scripted player plays full sessions back to back in record mode
// (game time moves only when stepped, so hours of booth time run fast) and the test checks that the game stays fast,
// keeps its memory flat, resets cleanly and never throws. Then the booth monitor is timed with a multi-day run log.
//   node tools/soak.mjs [--sessions 100]      (after ./gradlew site)
import { launch } from "./cdp.mjs";

const args = process.argv.slice(2);
const arg = (k, d) => { const i = args.indexOf(k); return i >= 0 ? args[i + 1] : d; };
const SESSIONS = Number(arg("--sessions", "100"));
let failures = 0;
const check = (ok, what, detail = "") => { if (!ok) failures++; console.log(`${ok ? "PASS" : "FAIL"} ${what}${detail ? "  (" + detail + ")" : ""}`); };

// The player runs inside the page, so a whole stretch of play is one round trip.
const BOT = String.raw`(() => {
  const DT = 1000 / 30;
  let rng = 12345;
  const rand = () => (rng = (rng * 1103515245 + 12345) & 0x7fffffff) / 0x7fffffff;
  const bot = {
    sessions: 0, abandoned: 0, idleResets: 0, boardTimeouts: 0, resultsTimeouts: 0, scores: [], times: [], wait: 0,
    last: {}, walkAway: false, plan: null, where: {},
    stepTimed() {
      const t0 = performance.now(); isolate.step(DT); const ms = performance.now() - t0;
      this.times.push(ms);
    },
    decide(s) {
      const changed = s.screen !== this.last.screen || s.phase !== this.last.phase || s.round !== this.last.round;
      if (changed && s.screen === "Title" && this.last.screen === "Play") this.idleResets++;
      if (changed && s.screen === "Title" && this.last.screen === "Board") this.boardTimeouts++;
      if (changed && s.screen === "Title" && this.last.screen === "Results") this.resultsTimeouts++;
      if (changed && s.screen === "Results" && this.last.screen === "Play") { this.sessions++; this.scores.push(s.score); }
      if (changed) this.wait = 0;
      this.last = s;
      if (this.wait > 0) { this.wait -= DT; return; }
      switch (s.screen) {
        case "Title":
          // Sometimes nobody is in line and the attract demo runs for a while.
          if (!this.titleWait) this.titleWait = rand() < 0.2 ? 12000 : 400 + rand() * 1500;
          this.titleWait -= DT;
          if (this.titleWait <= 0) { this.titleWait = 0; this.walkAway = rand() < 0.1; isolate.tap(960, 540); this.wait = 300; }
          return;
        case "Play":
          if (this.walkAway && s.round >= 1) return;           // the player leaves mid-game: the idle reset must fire
          if (s.phase === "Idle" && s.plan.length) {
            const spot = (s.traps.length && rand() < 0.15) ? s.traps[0] : s.plan[0];
            const [x, y] = s.spots[spot]; isolate.tap(x, y); this.wait = 300 + rand() * 600; return;
          }
          if (s.phase === "Duel" && s.duel.length) {
            const [x, y] = s.enemies[s.duel[0]]; isolate.tap(x, y); this.wait = 180 + rand() * 300; return;
          }
          return;
        case "Results":
          this.wait = 1200 + rand() * 1500;
          if (this.resultsSeen === s.score + ":" + this.sessions) {
            // Tap a real button: PLAY AGAIN (x 560-940) or LEADERBOARD (x 980-1360). A top-10 score shows one wide
            // ENTER YOUR INITIALS button (x 660-1260), which both points hit. Sometimes the player just leaves.
            if (rand() < 0.1) { this.wait = 1e9; return; }
            isolate.tap(rand() < 0.5 ? 750 : 1170, 868); return;
          }
          this.resultsSeen = s.score + ":" + this.sessions; return;
        case "Initials":
          for (const k of "ABC".split("").map(() => String.fromCharCode(65 + Math.floor(rand() * 26)))) isolate.key(k, false, false);
          isolate.key("Enter", false, false); this.wait = 500; return;
        case "Board":
          if (rand() < 0.5) { this.wait = 1e9; return; }      // nobody presses anything: the board must time out
          this.wait = 2000; isolate.key("Enter", false, false); return;
      }
    },
    run(frames) {
      for (let i = 0; i < frames; i++) {
        const s = JSON.parse(isolate.state());
        if (s.screen === "Play" && this.walkAway && s.round >= 1 && this.last.screen === "Play" && this.last.round === 0) this.abandoned++;
        this.decide(s);
        const where = s.screen + (s.screen === "Play" ? "/" + s.phase : "");
        this.where[where] = (this.where[where] || 0) + 1;
        this.stepTimed();
      }
      const t = this.times.slice().sort((a, b) => a - b);
      const out = { sessions: this.sessions, abandoned: this.abandoned, idleResets: this.idleResets, boardTimeouts: this.boardTimeouts, resultsTimeouts: this.resultsTimeouts,
        p50: t[Math.floor(t.length * 0.5)], p99: t[Math.floor(t.length * 0.99)], max: t[t.length - 1], frames: t.length,
        screen: this.last.screen, where: this.where };
      this.times = [];
      return JSON.stringify(out);
    },
  };
  window.__bot = bot;
  return "ok";
})()`;

const b = await launch({ query: "?record" });
const heap = async () => {
  await b.page("HeapProfiler.collectGarbage");
  return (await b.page("Runtime.getHeapUsage")).usedSize / 1048576;
};
try {
  await b.sleep(800);
  await b.evaluate("localStorage.clear(); localStorage.setItem('isolate.seconds','60')")   // the booth default: today's sites for everyone;
  await b.open("?record");
  for (let i = 0; i < 100 && (await b.evaluate("typeof isolate")) === "undefined"; i++) await b.sleep(50);
  await b.evaluate(BOT);

  // Warm up with a few sessions, then measure the baseline.
  let r = JSON.parse(await b.evaluate("__bot.run(30 * 60 * 6)"));
  const heap0 = await heap();
  const t0 = Date.now();
  const p99s = [], maxes = [];
  let frames = 0;
  while (r.sessions < SESSIONS) {
    r = JSON.parse(await b.evaluate("__bot.run(30 * 60 * 10)"));
    p99s.push(r.p99); maxes.push(r.max); frames += r.frames;
    console.log(`  ${r.sessions} sessions, ${(frames / 30 / 3600).toFixed(1)} h of booth time, frame p50 ${r.p50.toFixed(1)} ms, p99 ${r.p99.toFixed(1)} ms, heap ${(await heap()).toFixed(1)} MB`);
    if (process.env.SOAK_WHERE) console.log("    frames by screen: " + JSON.stringify(r.where));
    if (Date.now() - t0 > 40 * 60 * 1000) break;
  }
  const heap1 = await heap();
  const hours = frames / 30 / 3600;
  const runs = await b.evaluate("(localStorage.getItem('isolate.runs') || '').split('\\n').filter(Boolean).length");
  const board = JSON.parse(await b.evaluate("isolate.state()")).board;

  check(r.sessions >= SESSIONS, `played ${r.sessions} full sessions back to back`, `${hours.toFixed(1)} hours of booth time in ${((Date.now() - t0) / 60000).toFixed(1)} min`);
  check(r.abandoned > 0 && r.idleResets >= r.abandoned, "every game a player walked away from reset itself to the title", `${r.abandoned} walk-aways, ${r.idleResets} idle resets`);
  check(r.boardTimeouts > 0, "the leaderboard returns to the title when nobody touches it", `${r.boardTimeouts} times`);
  check(r.resultsTimeouts > 0, "the results screen returns to the title when nobody touches it", `${r.resultsTimeouts} times`);
  check(Math.max(...p99s) < 16, "99% of frames take under 16 ms throughout", `worst p99 ${Math.max(...p99s).toFixed(1)} ms, worst single frame ${Math.max(...maxes).toFixed(1)} ms (headless, no GPU)`);
  check(heap1 - heap0 < 5, "memory stays flat", `${heap0.toFixed(1)} MB after warm-up, ${heap1.toFixed(1)} MB after ${r.sessions} sessions`);
  check(runs >= r.sessions && board <= 10, "every run is logged and the board keeps its top 10", `${runs} runs in the log, ${board} on the board`);

  // The booth monitor reads the run log on every frame: time it with three busy days already in the log.
  const line = new Date().toISOString() + ",4200,8,7,6,1,320";
  await b.evaluate(`(() => { const old = new Date(Date.now() - 86400000 * 2).toISOString() + ",3000,7,6,5,1,350";
    const lines = []; for (let i = 0; i < 2400; i++) lines.push(i < 1600 ? old : ${JSON.stringify(line)});
    localStorage.setItem('isolate.runs', lines.join('\\n')); return lines.length; })()`);
  await b.open("?record&display=board");
  for (let i = 0; i < 100 && (await b.evaluate("typeof isolate")) === "undefined"; i++) await b.sleep(50);
  const disp = JSON.parse(await b.evaluate(`(() => { const t = []; for (let i = 0; i < 900; i++) { const a = performance.now();
    isolate.step(1000 / 30); t.push(performance.now() - a); } t.sort((x, y) => x - y);
    return JSON.stringify({ p50: t[450], p99: t[891], max: t[899] }); })()`));
  check(disp.p99 < 16, "booth monitor stays smooth with 2,400 runs in the log", `p50 ${disp.p50.toFixed(1)} ms, p99 ${disp.p99.toFixed(1)} ms`);
  check(b.errors.length === 0, "no page errors", b.errors.slice(0, 3).join(" | "));
} catch (e) {
  check(false, "soak test ran to the end", e.message);
} finally {
  await b.close();
}
console.log(failures ? `\n${failures} FAILED` : "\nALL PASSED");
process.exit(failures ? 1 : 0);
