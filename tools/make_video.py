"""Composes the demo video from tools/record.mjs's footage: title card, the game with captions underneath, how it works,
how it was built (with the real test output), closing card. 1920x1080, 30 fps, H.264 with AAC sound.

    python tools/make_video.py
    (needs Pillow and imageio-ffmpeg, both free: python -m pip install pillow imageio-ffmpeg)

Input:  build/video/frames/, marks.json and sounds.json (from node tools/record.mjs)
        build/video/e2e.txt and build/video/jvm.txt (output of node tools/e2e.mjs and ./gradlew jvmTest), optional
Output: build/video/isolate-demo.mp4

The soundtrack is the game's own effects, synthesised here the same way Sound.kt does in the browser: no music, nothing
licensed.
"""
from __future__ import annotations

import json
import math
import struct
import subprocess
import wave
from pathlib import Path

import imageio_ffmpeg
from PIL import Image, ImageDraw, ImageFont

ROOT = Path(__file__).resolve().parents[1]
VID = ROOT / "build" / "video"
W, H, FPS, RATE = 1920, 1080, 30, 44100
FONT, MONO = "C:/Windows/Fonts/bahnschrift.ttf", "C:/Windows/Fonts/consola.ttf"
BG, PANEL, LINE = (10, 16, 32), (14, 22, 40), (40, 56, 90)
TEXT, DIM, SKY, ENEMY, FREE, GOOD = (242, 246, 255), (138, 155, 189), (90, 200, 250), (255, 92, 108), (255, 193, 77), (91, 227, 154)


def font(size: int, bold: bool = False) -> ImageFont.FreeTypeFont:
    f = ImageFont.truetype(FONT, size)  # Bahnschrift, the game's own font; a variable font with a Bold instance
    if bold:
        f.set_variation_by_name("Bold")
    return f


def mono(size: int) -> ImageFont.FreeTypeFont:
    return ImageFont.truetype(MONO, size)


def wrap(d: ImageDraw.ImageDraw, text: str, f: ImageFont.FreeTypeFont, width: int) -> list[str]:
    lines, line = [], ""
    for word in text.split(" "):
        test = (line + " " + word).strip()
        if d.textlength(test, font=f) <= width:
            line = test
        else:
            lines.append(line)
            line = word
    return lines + [line]


def card() -> tuple[Image.Image, ImageDraw.ImageDraw]:
    img = Image.new("RGB", (W, H), BG)
    return img, ImageDraw.Draw(img)


def title_card() -> Image.Image:
    img, d = card()
    d.text((160, 300), "ISOLATE", font=font(200, True), fill=TEXT)
    d.text((166, 560), "Win the clutch. Take every fight one at a time.", font=font(56), fill=SKY)
    d.text((166, 660), "A 75-second mini game for an esports booth. Plays in any browser, mouse or touch.", font=font(36), fill=TEXT)
    d.text((166, 940), "Cloud9 × JetBrains \u201cSky's The Limit\u201d hackathon · Category 3: Event Mini Game", font=font(30), fill=DIM)
    return img


def rules_card() -> Image.Image:
    img, d = card()
    d.text((120, 90), "How it works", font=font(72, True), fill=TEXT)
    rows = [
        (SKY, "Tap a letter to move there and peek.",
         "You start out of sight, and the route to every letter stays out of every cone: the only fight is the peek."),
        (ENEMY, "Tap the enemy to shoot it before its ring closes.",
         "The ring is the enemy's aim closing in. An enemy looking away has no ring and never shoots: a free kill."),
        (FREE, "Every letter says the odds: FREE, 1v1 or 1v2.",
         "1v2 is a crossfire. Take one of those enemies from another letter first: isolate the fight."),
        (GOOD, "Every site is generated, and every site is fair.",
         "A solver proves each one can be cleared without facing two guns at once, and becomes the coach's plan."),
    ]
    y = 250
    for color, head, body in rows:
        d.rounded_rectangle((120, y, W - 120, y + 160), 16, fill=PANEL, outline=LINE, width=2)
        d.rectangle((120, y + 16, 128, y + 144), fill=color)
        d.text((160, y + 26), head, font=font(42, True), fill=TEXT)
        d.text((160, y + 92), body, font=font(32), fill=DIM)
        y += 190
    return img


def tail(path: Path, keep) -> list[str]:
    if not path.exists():
        return []
    return [l.rstrip() for l in path.read_text(encoding="utf-8", errors="replace").splitlines() if keep(l)]


def built_card() -> Image.Image:
    img, d = card()
    d.text((120, 80), "How it was built", font=font(72, True), fill=TEXT)
    bullets = [
        "Claude Code, an AI coding agent, wrote the game in Kotlin Multiplatform: game rules shared by the browser and "
        "the JVM tests, a canvas front end, sounds synthesised with Web Audio.",
        "IntelliJ IDEA is the quality gate: its formatter and inspections run headless on every change.",
        "Tests prove every generated site is fair, and a headless browser plays the real page with real clicks.",
    ]
    y = 210
    for b in bullets:
        for i, line in enumerate(wrap(d, b, font(34), 1640)):
            d.text((150 if i else 120, y), ("•  " if i == 0 else "") + line, font=font(34), fill=TEXT)
            y += 48
        y += 12
    jvm = tail(VID / "jvm.txt", lambda l: l.strip())
    e2e = [l.split(" · screenshots")[0] for l in tail(VID / "e2e.txt", lambda l: l.startswith(("PASS", "FAIL", "ALL")))]
    out = ["> ./gradlew jvmTest"] + jvm[-1:] + ["", "> node tools/e2e.mjs"] + e2e[:4] + ["  …"] + e2e[-1:]
    top = max(y + 20, 600)
    d.rounded_rectangle((120, top, W - 120, H - 60), 14, fill=(6, 10, 20), outline=LINE, width=2)
    for i, line in enumerate(out[:11]):
        col = SKY if line.startswith(">") else (GOOD if line.startswith(("PASS", "ALL", "BUILD")) or "tests passed" in line else DIM)
        d.text((150, top + 22 + i * 34), line[:110], font=mono(26), fill=col)
    return img


def end_card() -> Image.Image:
    img, d = card()
    d.text((120, 150), "Play it now", font=font(72, True), fill=TEXT)
    d.text((120, 270), "sourishv.github.io/isolate", font=font(84, True), fill=SKY)
    d.text((120, 400), "Code: github.com/sourishv/isolate  (MIT)", font=font(40), fill=TEXT)
    d.text((120, 470), "For a booth: open ?display=board on a second screen for today's live top 10.", font=font(34), fill=DIM)
    d.text((120, 940), "All names, art and sounds are original. No music.", font=font(28), fill=DIM)
    return img


# ------------------------------------------------------------------ footage
CAPTIONS = {
    "screen_Title": "A booth visitor walks up: one tap to play, no sign-up.",
    "round1": "Red cones show where enemies aim. Each letter says what you'll face there: FREE, 1v1 or 1v2.",
    "hover": "Hover a letter to see its sightlines: red is aiming at you, yellow is looking away.",
    "first_fight": "Tap the enemy to shoot. The first fight waits, so nobody dies before learning to shoot.",
    "cleared": "Site clear. Each round is a little harder: more enemies, faster rings.",
    "walk_into_crossfire": "Now we walk into a 1v2 on purpose: two guns on one letter.",
    "crossfire_death": "Caught in a crossfire. The coach draws the order that works, along the real corridors.",
    "round3": "New site, new cones. Each letter tells you what you'll face before you go.",
    "clutch_attempt": "A 1v2 can still be won with fast hands, for a clutch bonus.",
    "round5": "The skill: free kills first, then 1v1s, until the crossfire is only a 1v1.",
    "round7": "Every site has a fair order. A solver proves it before the round starts.",
    "time": "Time.",
    "screen_Results": "Results, with the lesson spelled out.",
    "screen_Initials": "Initials with a keyboard or the on-screen arrows.",
    "screen_Board": "Same sites for everyone each day, so today's top 10 is a fair fight.",
    "attract": "Left alone, it plays the coach's plan to draw a crowd.",
    "operator": "Booth staff get a hidden panel: session length, sound, daily or random sites, a CSV run log.",
}


def caption_band(text: str) -> Image.Image:
    band = Image.new("RGB", (W, H - 900), BG)
    d = ImageDraw.Draw(band)
    f = font(40)
    lines = wrap(d, text, f, 1700)
    y = (band.height - 54 * len(lines)) // 2
    for line in lines:
        d.text(((W - d.textlength(line, font=f)) / 2, y), line, font=f, fill=TEXT)
        y += 54
    return band


def captions(marks: list[dict]) -> list[tuple[int, str]]:
    seen, out = set(), []
    for m in marks:
        name = m["name"]
        if name in CAPTIONS and name not in seen:
            seen.add(name)
            out.append((m["frame"], CAPTIONS[name]))
    return sorted(out)


# ------------------------------------------------------------------ sound (as Sound.kt plays it)
def tone(buf: list[float], at: float, freq: float, ms: int, kind: str = "sine", gain: float = 0.18,
         slide: float | None = None, delay: int = 0) -> None:
    start = int((at + delay / 1000) * RATE)
    n = int(ms / 1000 * RATE)
    phase = 0.0
    for i in range(n):
        k = i / n
        f = freq * (slide / freq) ** k if slide else freq
        phase += f / RATE
        p = phase % 1.0
        wave_ = {"sine": math.sin(2 * math.pi * p), "square": 1.0 if p < 0.5 else -1.0,
                 "triangle": 4 * abs(p - 0.5) - 1, "sawtooth": 2 * p - 1}[kind]
        g = gain * (0.0001 / gain) ** k
        j = start + i
        if 0 <= j < len(buf):
            buf[j] += wave_ * g


def effect(buf: list[float], at: float, name: str) -> None:
    if name == "peek":
        tone(buf, at, 320, 120, "triangle", 0.10, slide=520)
    elif name == "hit":
        tone(buf, at, 880, 70, "square", 0.07)
        tone(buf, at, 1320, 90, "sine", 0.08, delay=30)
    elif name == "whiff":
        tone(buf, at, 180, 60, "sine", 0.05)
    elif name == "crossfire":
        tone(buf, at, 700, 160, "sawtooth", 0.06)
        tone(buf, at, 740, 160, "sawtooth", 0.06, delay=90)
    elif name == "died":
        tone(buf, at, 300, 500, "sawtooth", 0.12, slide=60)
    elif name == "clutch":
        for i, f in enumerate([660, 880, 1320]):
            tone(buf, at, f, 140, "square", 0.06, delay=i * 70)
    elif name == "cleared":
        for i, f in enumerate([523, 659, 784, 1047]):
            tone(buf, at, f, 180, "triangle", 0.12, delay=i * 80)
    elif name in ("tick", "tick_last"):
        tone(buf, at, 1200 if name == "tick_last" else 900, 60, "sine", 0.08)
    elif name == "over":
        for i, f in enumerate([784, 659, 523]):
            tone(buf, at, f, 260, "triangle", 0.12, delay=i * 140)
    elif name == "click":
        tone(buf, at, 600, 40, "sine", 0.06)


def write_wav(path: Path, buf: list[float]) -> None:
    peak = max(0.3, max(abs(x) for x in buf))
    with wave.open(str(path), "wb") as w:
        w.setnchannels(1)
        w.setsampwidth(2)
        w.setframerate(RATE)
        w.writeframes(b"".join(struct.pack("<h", int(32000 * x / peak * 0.8)) for x in buf))


# ------------------------------------------------------------------ output
class Writer:
    def __init__(self, out: Path):
        self.proc = subprocess.Popen(
            [imageio_ffmpeg.get_ffmpeg_exe(), "-y", "-loglevel", "error", "-f", "rawvideo", "-pix_fmt", "rgb24",
             "-s", f"{W}x{H}", "-r", str(FPS), "-i", "-", "-an", "-c:v", "libx264", "-pix_fmt", "yuv420p",
             "-preset", "medium", "-crf", "20", "-movflags", "+faststart", str(out)], stdin=subprocess.PIPE)
        self.frames = 0

    def put(self, img: Image.Image) -> None:
        self.proc.stdin.write(img.convert("RGB").tobytes())
        self.frames += 1

    def hold(self, img: Image.Image, seconds: float, fade: float = 0.4) -> None:
        n, nf = int(seconds * FPS), int(fade * FPS)
        black = Image.new("RGB", (W, H), (0, 0, 0))
        for i in range(n):
            k = min(1.0, (i + 1) / nf, (n - i) / nf)
            self.put(img if k >= 1 else Image.blend(black, img, k))

    def close(self) -> None:
        self.proc.stdin.close()
        self.proc.wait()


def main() -> None:
    rec = json.loads((VID / "marks.json").read_text(encoding="utf-8"))
    sounds = json.loads((VID / "sounds.json").read_text(encoding="utf-8"))
    caps = captions(rec["marks"])
    silent = VID / "isolate-silent.mp4"
    w = Writer(silent)
    w.hold(title_card(), 5.0)
    start = w.frames
    bands: dict[str, Image.Image] = {}
    frames = sorted((VID / "frames").glob("*.jpg"))
    for i, path in enumerate(frames):
        text = next((t for f, t in reversed(caps) if f <= i), caps[0][1] if caps else "")
        if text not in bands:
            bands[text] = caption_band(text)
        img = Image.new("RGB", (W, H), BG)
        img.paste(Image.open(path).convert("RGB").resize((1600, 900), Image.LANCZOS), (160, 0))
        img.paste(bands[text], (0, 900))
        w.put(img)
    w.hold(rules_card(), 11.0)
    w.hold(built_card(), 10.0)
    w.hold(end_card(), 8.0)
    w.close()

    buf = [0.0] * (int(w.frames / FPS * RATE) + RATE)
    for s in sounds:
        effect(buf, (start + s["frame"]) / FPS, s["name"])
    audio = VID / "isolate-sound.wav"
    write_wav(audio, buf)
    out = VID / "isolate-demo.mp4"
    subprocess.run([imageio_ffmpeg.get_ffmpeg_exe(), "-y", "-loglevel", "error", "-i", str(silent), "-i", str(audio),
                    "-c:v", "copy", "-c:a", "aac", "-b:a", "128k", "-shortest", "-movflags", "+faststart", str(out)],
                   check=True)
    total = w.frames / FPS
    print(f"{out}  {total:.1f} s  (footage {len(frames) / FPS:.1f} s, {len(sounds)} sounds)  {out.stat().st_size / 1e6:.1f} MB")
    if total >= 180:
        raise SystemExit("too long: the hackathon allows under 3 minutes")


if __name__ == "__main__":
    main()
