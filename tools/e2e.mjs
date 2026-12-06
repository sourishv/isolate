// End-to-end check: serves build/site, drives it in headless Chrome over the DevTools protocol
// with real mouse and keyboard events, checks game state, and saves screenshots.
//   node tools/e2e.mjs [--shots dir] [--jvm-fingerprint N]
import { createServer } from "node:http";
import { readFile, mkdir, writeFile, rm } from "node:fs/promises";
import { spawn } from "node:child_process";
import { join, extname, resolve } from "node:path";
import { tmpdir } from "node:os";

const args = process.argv.slice(2);
const arg = (k, d) => { const i = args.indexOf(k); return i >= 0 ? args[i + 1] : d; };
const root = resolve("build/site");
const shots = resolve(arg("--shots", "build/e2e"));
const chromePath = arg("--chrome", "C:/Program Files/Google/Chrome/Application/chrome.exe");
const jvmFp = arg("--jvm-fingerprint", null);
await mkdir(shots, { recursive: true });

const types = { ".html": "text/html", ".mjs": "text/javascript", ".js": "text/javascript", ".png": "image/png" };
const server = createServer(async (req, res) => {
  const path = join(root, decodeURIComponent(req.url.split("?")[0]).replace(/\/$/, "/index.html"));
  let body;
  try { body = await readFile(path); } catch { res.writeHead(404); res.end(); return; }
  res.writeHead(200, { "content-type": types[extname(path)] ?? "application/octet-stream" });
  res.end(body);
});
await new Promise(r => server.listen(0, "127.0.0.1", r));
const url = `http://127.0.0.1:${server.address().port}/`;

const profile = join(tmpdir(), "isolate-e2e-" + Date.now());
const chrome = spawn(chromePath, ["--headless=new", "--remote-debugging-port=0", `--user-data-dir=${profile}`,
  "--window-size=1920,1080", "--autoplay-policy=no-user-gesture-required", "--no-first-run", "about:blank"], { stdio: ["ignore", "ignore", "pipe"] });
const wsUrl = await new Promise((ok, fail) => {
  let buf = "";
  chrome.stderr.on("data", d => { buf += d; const m = buf.match(/DevTools listening on (ws:\S+)/); if (m) ok(m[1]); });
  setTimeout(() => fail(new Error("chrome did not start")), 20000);
});

const ws = new WebSocket(wsUrl);
await new Promise(r => ws.addEventListener("open", r, { once: true }));
let nextId = 1;
const pending = new Map();
const errors = [];
ws.addEventListener("message", ev => {
  const msg = JSON.parse(ev.data);
  if (msg.id && pending.has(msg.id)) { const { ok, fail } = pending.get(msg.id); pending.delete(msg.id); msg.error ? fail(new Error(JSON.stringify(msg.error))) : ok(msg.result); }
  if (msg.method === "Runtime.exceptionThrown") errors.push(msg.params.exceptionDetails.exception?.description ?? msg.params.exceptionDetails.text);
  if (msg.method === "Runtime.consoleAPICalled" && msg.params.type === "error") errors.push(msg.params.args.map(a => a.value ?? a.description).join(" "));
});
const send = (method, params = {}, sessionId) => new Promise((ok, fail) => {
  const id = nextId++; pending.set(id, { ok, fail }); ws.send(JSON.stringify({ id, method, params, sessionId }));
});
const { targetId } = await send("Target.createTarget", { url: "about:blank" });
const { sessionId } = await send("Target.attachToTarget", { targetId, flatten: true });
const page = (m, p) => send(m, p, sessionId);
await page("Runtime.enable");
await page("Page.enable");
await page("Emulation.setDeviceMetricsOverride", { width: 1920, height: 1080, deviceScaleFactor: 1, mobile: false });

const sleep = ms => new Promise(r => setTimeout(r, ms));
const evaluate = async expr => (await page("Runtime.evaluate", { expression: expr, returnByValue: true })).result.value;
const state = async () => JSON.parse(await evaluate("typeof isolate === 'undefined' ? '{}' : isolate.state()"));
const click = async (x, y) => {
  for (const type of ["mouseMoved", "mousePressed", "mouseReleased"])
    await page("Input.dispatchMouseEvent", { type, x, y, button: "left", clickCount: 1, pointerType: "mouse" });
};
const key = async (k, mods = 0) => {
  await page("Input.dispatchKeyEvent", { type: "keyDown", key: k, text: k.length === 1 ? k : undefined, modifiers: mods, windowsVirtualKeyCode: k.length === 1 ? k.toUpperCase().charCodeAt(0) : (k === "Enter" ? 13 : 0) });
  await page("Input.dispatchKeyEvent", { type: "keyUp", key: k, modifiers: mods });
};
const shot = async name => {
  const { data } = await page("Page.captureScreenshot", { format: "png" });
  await writeFile(join(shots, name + ".png"), Buffer.from(data, "base64"));
};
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
  await page("Page.navigate", { url });
  await sleep(800);
  await evaluate("localStorage.clear(); localStorage.setItem('isolate.seconds','45')");
  await page("Page.navigate", { url });
  console.log("probe", await evaluate("typeof isolate + ' ' + document.readyState + ' ' + [...document.scripts].map(s => s.src).join()"));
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
  check(s.phase === "Dead", "standing in a crossfire and freezing gets you traded");
  await sleep(400);
  await shot("06_traded_coach");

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
} catch (err) {
  check(false, String(err.stack ?? err));
} finally {
  check(errors.length === 0, "no page errors" + (errors.length ? ": " + errors.join(" | ") : ""));
  ws.close(); chrome.kill(); server.close();
  await sleep(500);
  await rm(profile, { recursive: true, force: true }).catch(() => {});
  const failed = checks.filter(c => !c[0]).length;
  console.log(failed ? `${failed} FAILED` : `ALL ${checks.length} PASSED`, "· screenshots in", shots);
  process.exit(failed ? 1 : 0);
}
