// Shared harness: serves build/site, starts headless Chrome and talks to it over the DevTools protocol.
import { createServer } from "node:http";
import { readFile, writeFile, rm } from "node:fs/promises";
import { spawn } from "node:child_process";
import { join, extname, resolve } from "node:path";
import { tmpdir } from "node:os";

const TYPES = { ".html": "text/html", ".mjs": "text/javascript", ".js": "text/javascript", ".png": "image/png" };

export async function launch({ url = null, query = "", chrome = "C:/Program Files/Google/Chrome/Application/chrome.exe" } = {}) {
  const root = resolve("build/site");
  const server = createServer(async (req, res) => {
    const path = join(root, decodeURIComponent(req.url.split("?")[0]).replace(/\/$/, "/index.html"));
    let body;
    try { body = await readFile(path); } catch { res.writeHead(404); res.end(); return; }
    res.writeHead(200, { "content-type": TYPES[extname(path)] ?? "application/octet-stream" });
    res.end(body);
  });
  await new Promise(r => server.listen(0, "127.0.0.1", r));
  const pageUrl = (url ?? `http://127.0.0.1:${server.address().port}/`) + query;

  const profile = join(tmpdir(), "isolate-cdp-" + Date.now());
  const proc = spawn(chrome, ["--headless=new", "--remote-debugging-port=0", `--user-data-dir=${profile}`,
    "--window-size=1920,1080", "--autoplay-policy=no-user-gesture-required", "--no-first-run", "--mute-audio", "about:blank"],
    { stdio: ["ignore", "ignore", "pipe"] });
  const wsUrl = await new Promise((ok, fail) => {
    let buf = "";
    proc.stderr.on("data", d => { buf += d; const m = buf.match(/DevTools listening on (ws:\S+)/); if (m) ok(m[1]); });
    setTimeout(() => fail(new Error("chrome did not start")), 20000);
  });
  const ws = new WebSocket(wsUrl);
  await new Promise(r => ws.addEventListener("open", r, { once: true }));
  let nextId = 1;
  const pending = new Map();
  const errors = [];
  ws.addEventListener("message", ev => {
    const msg = JSON.parse(ev.data);
    if (msg.id && pending.has(msg.id)) {
      const { ok, fail } = pending.get(msg.id); pending.delete(msg.id);
      msg.error ? fail(new Error(JSON.stringify(msg.error))) : ok(msg.result);
    }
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
    await page("Input.dispatchKeyEvent", { type: "keyDown", key: k, text: k.length === 1 ? k : undefined, modifiers: mods,
      windowsVirtualKeyCode: k.length === 1 ? k.toUpperCase().charCodeAt(0) : (k === "Enter" ? 13 : 0) });
    await page("Input.dispatchKeyEvent", { type: "keyUp", key: k, modifiers: mods });
  };
  const shot = async (file, format = "png", quality = 92) => {
    const { data } = await page("Page.captureScreenshot", { format, quality: format === "jpeg" ? quality : undefined });
    await writeFile(file, Buffer.from(data, "base64"));
  };
  const open = async (q = query) => {
    await page("Page.navigate", { url: (url ?? `http://127.0.0.1:${server.address().port}/`) + q });
  };
  const close = async () => {
    ws.close(); proc.kill(); server.close();
    await sleep(500);
    await rm(profile, { recursive: true, force: true }).catch(() => {});
  };
  return { page, evaluate, state, click, key, shot, open, close, errors, sleep, pageUrl };
}
