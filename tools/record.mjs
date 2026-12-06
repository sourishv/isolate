// Records gameplay for the demo video. The page runs in record mode (?record), so game time only moves when
// we step it: every frame is captured at exactly 30 fps however slow the capture is. A scripted player
// moves a drawn cursor and clicks like a person would (thinking pauses, reaction times).
//   node tools/record.mjs [--out build/video] [--seed N]
// Output: frames/%05d.jpg, marks.json (named moments by frame), sounds.json (effect name by frame).
import { mkdir, rm, writeFile } from "node:fs/promises";
import { join, resolve } from "node:path";
import { launch } from "./cdp.mjs";

const args = process.argv.slice(2);
const arg = (k, d) => { const i = args.indexOf(k); return i >= 0 ? args[i + 1] : d; };
const out = resolve(arg("--out", "build/video"));
const seed = Number(arg("--seed", "20270112"));
const FPS = 30, DT = 1000 / FPS;
await rm(join(out, "frames"), { recursive: true, force: true });
await mkdir(join(out, "frames"), { recursive: true });

const b = await launch();
await b.open(`?record&seed=${seed}`);
await b.sleep(800);
await b.evaluate("localStorage.clear(); localStorage.setItem('isolate.seconds','60')");
await b.open(`?record&seed=${seed}`);
for (let i = 0; i < 100 && (await b.evaluate("typeof isolate")) === "undefined"; i++) await b.sleep(50);

let frame = 0, vnow = 0;
const marks = [], frameTimes = [];
const mark = name => { marks.push({ name, frame }); console.log(`${(frame / FPS).toFixed(1)}s ${name}`); };
let cx = 1500, cy = 900;
const queue = [];
const ease = t => t < 0.5 ? 2 * t * t : 1 - (-2 * t + 2) ** 2 / 2;
const wait = ms => queue.push({ t: "wait", ms });
const moveTo = (x, y, ms = 380) => queue.push({ t: "move", x, y, ms });
const press = () => queue.push({ t: "click" });
const key = (k, ctrl = false, shift = false) => queue.push({ t: "key", k, ctrl, shift });

async function capture() {
  await b.evaluate(`isolate.cursor(${cx}, ${cy}, false)`);
  await b.shot(join(out, "frames", String(frame).padStart(5, "0") + ".jpg"), "jpeg", 90);
  frameTimes.push(vnow);
  frame++;
}

/** Runs queued actions for one frame; returns when the frame's time is used up. */
async function act() {
  let budget = DT;
  while (budget > 0 && queue.length) {
    const a = queue[0];
    if (a.t === "wait") { const used = Math.min(budget, a.ms); a.ms -= used; budget -= used; if (a.ms <= 0) queue.shift(); }
    else if (a.t === "move") {
      a.from ??= [cx, cy]; a.done ??= 0;
      const used = Math.min(budget, a.ms - a.done); a.done += used; budget -= used;
      const k = ease(a.done / a.ms);
      cx = a.from[0] + (a.x - a.from[0]) * k; cy = a.from[1] + (a.y - a.from[1]) * k;
      if (a.done >= a.ms) queue.shift();
    }
    else if (a.t === "click") { await b.evaluate(`isolate.cursor(${cx}, ${cy}, true)`); queue.shift(); }
    else if (a.t === "mark") { mark(a.name); queue.shift(); }
    else if (a.t === "key") { await b.evaluate(`isolate.key(${JSON.stringify(a.k)}, ${a.ctrl}, ${a.shift})`); queue.shift(); }
  }
}

async function tick(captureIt = true) {
  await act();
  await b.evaluate(`isolate.step(${DT})`);
  vnow += DT;
  if (captureIt) await capture();
}

// ------------------------------------------------------------------ the scripted player
let last = {}, duelStart = -1, trapDone = false, clutchDone = false, phaseFrames = 0, freeze = false, hovered = false;
async function decide(s) {
  const changed = s.screen !== last.screen || s.phase !== last.phase || s.round !== last.round;
  if (changed) {
    phaseFrames = 0;
    if (s.screen === "Play" && s.phase === "Ready") mark("round" + (s.round + 1));
    if (s.phase === "Duel") { duelStart = frame; mark(s.firstFight ? "first_fight" : "duel"); }
    if (s.phase === "Dead") { mark(s.crossfireDeath ? "crossfire_death" : "too_slow"); freeze = false; }
    if (s.phase === "Cleared") mark("cleared");
    if (s.phase === "Over") mark("time");
    if (s.screen !== last.screen) mark("screen_" + s.screen);
    if (["Dead", "Cleared", "Ready", "Over"].includes(s.phase)) queue.length = 0;
  } else phaseFrames++;
  last = s;
  if (queue.length) return;
  if (s.screen === "Title") { wait(1100); moveTo(370, 778, 650); wait(150); press(); return; }
  if (s.screen === "Results") { wait(2600); moveTo(960, 868, 600); wait(150); press(); return; }
  if (s.screen === "Initials") { wait(700); for (const k of "ACE") { key(k); wait(320); } wait(600); moveTo(960, 848, 500); wait(120); press(); return; }
  if (s.screen !== "Play") return;
  if (s.phase === "Idle") {
    let spot = s.plan[0];
    if (s.round === 1 && !trapDone && s.traps.length) { spot = s.traps[0]; trapDone = true; freeze = true; mark("walk_into_crossfire"); }
    else if (s.round === 3 && !clutchDone && s.traps.length) { spot = s.traps[0]; clutchDone = true; mark("clutch_attempt"); }
    const [x, y] = s.spots[spot];
    if (s.round === 0 && !hovered) {
      // Show what hovering a letter does: its sightlines to the enemies it can see.
      hovered = true;
      const other = s.spots.findIndex((_, i) => i !== spot);
      const [hx, hy] = s.spots[other >= 0 ? other : spot];
      wait(1800); moveTo(hx + 6, hy + 4, 600);
      queue.push({ t: "mark", name: "hover" });
      wait(2200);
    }
    wait(s.round < 2 ? 900 : 420);
    moveTo(x + 6, y + 4, 360);
    wait(60);
    press();
    return;
  }
  if (s.phase === "Duel" && s.duel.length) {
    if (freeze) return;   // frozen in the crossfire on purpose
    if (s.firstFight && frame - duelStart < 75) return;   // let the "TAP!" prompt show before the first shot
    const fast = s.round === 3 && clutchDone && frame - duelStart < 30;
    const sinceStart = (frame - duelStart) * DT;
    const react = (fast ? 150 : 330) - sinceStart;
    if (react > 0) wait(react);
    const [x, y] = s.enemies[s.duel[0]];
    moveTo(x + 4, y + 6, fast ? 90 : 170);
    press();
    wait(fast ? 0 : 90);
  }
}

// Gameplay: title → 60 s session → results → initials → board.
while (true) {
  const s = await b.state();
  await decide(s);
  if (s.screen === "Board" && phaseFrames > 75) break;
  await tick();
  if (frame > 30 * 120) throw new Error("recording ran too long");
}
mark("board_done");
// Let the booth go idle without filming, then film the attract demo.
for (let i = 0; i < 30 * 26; i++) await tick(false);
cx = -100; cy = -100;
mark("attract");
for (let i = 0; i < 30 * 9; i++) await tick();
// The operator panel.
cx = 1500; cy = 900;
queue.push({ t: "key", k: "o", ctrl: true, shift: true });
mark("operator");
wait(900); moveTo(1185, 325, 500); wait(1200); moveTo(1170, 745, 500); wait(1500);
for (let i = 0; i < 30 * 5; i++) await tick();
mark("end");

const sounds = JSON.parse(await b.evaluate("isolate.sounds()"));
const soundFrames = sounds.map(([ms, name]) => {
  let i = frameTimes.findIndex(t => t >= ms);
  return i < 0 ? null : { frame: i, name };
}).filter(x => x && Math.abs(frameTimes[x.frame] - sounds.find(s => s[1] === x.name)?.[0]) >= 0);
await writeFile(join(out, "marks.json"), JSON.stringify({ fps: FPS, frames: frame, marks }, null, 1));
await writeFile(join(out, "sounds.json"), JSON.stringify(soundFrames));
console.log(`${frame} frames (${(frame / FPS).toFixed(1)} s), ${soundFrames.length} sounds, errors: ${b.errors.length ? b.errors.join(" | ") : "none"}`);
await b.close();
