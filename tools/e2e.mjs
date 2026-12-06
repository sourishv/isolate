// End-to-end check: serves build/site, drives it in headless Chrome over the DevTools protocol
// with real mouse and keyboard events, checks game state, and saves screenshots.
//   node tools/e2e.mjs [--shots dir] [--jvm-fingerprint N] [--url https://... to test a deployed copy]
import { mkdir } from "node:fs/promises";
import { join, resolve } from "node:path";
import { launch } from "./cdp.mjs";

const args = process.argv.slice(2);
const arg = (k, d) => { const i = args.indexOf(k); return i >= 0 ? args[i + 1] : d; };
const shots = resolve(arg("--shots", "build/e2e"));
const jvmFp = arg("--jvm-fingerprint", null);
await mkdir(shots, { recursive: true });
const browser = await launch({ url: arg("--url", null), chrome: arg("--chrome", undefined) });
const { evaluate, state, click, key, sleep, errors } = browser;
const shot = name => browser.shot(join(shots, name + ".png"));
const waitFor = async (pred, what, ms = 15000) => {
  const t0 = Date.now();
  while (Date.now() - t0 < ms) { const s = await state(); if (pred(s)) return s; await sleep(40); }
  throw new Error("timed out waiting for " + what + ": " + JSON.stringify(await state()));
};

const checks = [];
const check = (ok, what) => { checks.push([ok, what]); console.log((ok ? "PASS " : "FAIL ") + what); };

async function playRound(s, { trap = false } = {}) {
  s = await waitFor(x => x.phase === "Idle", "idle");
  const startRound = s.round;
  if (trap) {
    const spot = s.spots[s.traps[0]];
    await click(spot[0], spot[1]);
    await waitFor(x => x.phase === "Duel", "crossfire duel");
    await shot("04_crossfire");
    return waitFor(x => x.phase === "Dead", "death in crossfire", 5000);
  }
  while (true) {
    s = await waitFor(x => x.phase === "Idle" || x.phase === "Cleared" || x.round !== startRound || x.phase === "Over", "idle or cleared");
    if (s.phase !== "Idle" || s.round !== startRound) return s;
    const spot = s.spots[s.plan[0]];
    await click(spot[0], spot[1]);
    s = await waitFor(x => x.phase === "Duel" || x.phase === "Idle" || x.phase === "Over", "duel");
    while (s.phase === "Duel" && s.duel.length) {
      await sleep(120);
      const e = s.enemies[s.duel[0]];
      await click(e[0], e[1]);
      s = await state();
    }
  }
}

try {
  await browser.open();
  await sleep(800);
  await evaluate("localStorage.clear(); localStorage.setItem('isolate.seconds','45')");
  await browser.open();
  await waitFor(x => x.screen === "Title", "title");
  await sleep(500);
  await shot("01_title");
  if (jvmFp) check(String(await evaluate("isolate.fingerprint(20261206, 0)")) === jvmFp, `browser level matches JVM level (${jvmFp})`);

  await click(370, 778);   // TAP TO PLAY
  let s = await waitFor(x => x.screen === "Play", "play screen");
  check(s.round === 0 && s.seconds >= 44, "game starts at round 1 with the operator's 45 s clock");
  s = await waitFor(x => x.phase === "Idle", "idle");
  await shot("02_round1");
  const plan = s.plan;
  const spot = s.spots[plan[0]];
  await click(spot[0], spot[1]);
  s = await waitFor(x => x.phase === "Duel", "first duel");
  await sleep(250);
  await shot("03_duel");
  check(s.firstFight, "the first fight is marked as the one that teaches shooting");
  await sleep(3000);
  s = await state();
  check(s.phase === "Duel", "the first fight waits for the first shot instead of killing a new player");
  const before = s.score;
  const e = s.enemies[s.duel[0]];
  await click(e[0], e[1]);
  s = await state();
  check(s.score > before, "clicking an enemy during a duel scores");
  s = await playRound(s);
  check(s.cleared >= 1, "round 1 cleared by following the plan");
  await shot("05_cleared");

  s = await waitFor(x => x.phase === "Idle" && x.round === 1, "round 2");
  check(s.traps.length > 0, "round 2 has a crossfire trap");
  s = await playRound(s, { trap: true });
  check(s.phase === "Dead" && s.crossfireDeath, "standing in a crossfire and freezing kills you, and says it was a crossfire");
  await sleep(400);
  await shot("06_crossfire_coach");

  // Play on until the clock runs out.
  while ((await state()).phase !== "Over") {
    s = await state();
    if (s.phase === "Idle") await playRound(s); else await sleep(80);
  }
  s = await waitFor(x => x.screen === "Results", "results", 8000);
  await sleep(300);
  await shot("07_results");
  check(s.cleared >= 2, `cleared ${s.cleared} sites in 45 s`);
  await click(960, 868);   // ENTER YOUR INITIALS
  await waitFor(x => x.screen === "Initials", "initials");
  for (const k of ["J", "B", "Z"]) await key(k);
  await shot("08_initials");
  await key("Enter");
  s = await waitFor(x => x.screen === "Board", "board");
  check(s.board === 1, "score saved to today's board");
  await sleep(300);
  await shot("09_board");
  await click(960, 948);   // PLAY
  await waitFor(x => x.screen === "Play", "replay");
  await key("Escape");
  await waitFor(x => x.screen === "Title", "back to title");
  await key("O", 2 | 8);   // Ctrl+Shift+O
  s = await waitFor(x => x.operator, "operator panel");
  await sleep(200);
  await shot("10_operator");
  await click(960, 880);   // CLOSE
  s = await waitFor(x => !x.operator, "operator closed");
  check(true, "operator panel opens with Ctrl+Shift+O and closes");
  await sleep(9800);       // attract mode starts after 9 s idle
  await sleep(2500);
  await shot("11_attract");

  // Booth monitor: a second screen showing today's board, updated live from local storage.
  await browser.open("?display=board");
  s = await waitFor(x => x.display && x.board === 1, "display board");
  await sleep(1200);
  check(s.flash === "", "booth monitor shows today's board without a false 'new score' banner");
  // The game window (same browser) saves a new top score.
  await evaluate(`(() => { const d = new Date();
    const k = "isolate.board." + d.getFullYear() + "-" + String(d.getMonth() + 1).padStart(2, "0") + "-" + String(d.getDate()).padStart(2, "0");
    localStorage.setItem(k, "TOP:99999;" + (localStorage.getItem(k) || "")); })()`);
  s = await waitFor(x => x.flash === "TOP", "new score on the display");
  check(s.board === 2 && s.flashPlace === 0, "booth monitor picks up a new #1 within a second");
  await sleep(700);
  await shot("12_display_new1");
  await sleep(6000);
  await shot("13_display");
} catch (err) {
  check(false, String(err.stack ?? err));
} finally {
  check(errors.length === 0, "no page errors" + (errors.length ? ": " + errors.join(" | ") : ""));
  await browser.close();
  const failed = checks.filter(c => !c[0]).length;
  console.log(failed ? `${failed} FAILED` : `ALL ${checks.length} PASSED`, "· screenshots in", shots);
  process.exit(failed ? 1 : 0);
}
