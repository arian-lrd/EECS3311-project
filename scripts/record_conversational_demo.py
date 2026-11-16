"""Capture a real, isolated HuntAssist chat and render its timestamped terminal replay.

No output is synthesized. The JSON transcript retains the exact PTY output and wall
times; the video compresses idle waits and declares that edit on every frame.
Requires Pillow and FFmpeg. All active requests target the bundled loopback lab.
"""

import argparse
import errno
import hashlib
import json
import os
import pty
import re
import select
import subprocess
import tempfile
import textwrap
import time
from pathlib import Path
from urllib.request import urlopen

from PIL import Image, ImageDraw, ImageFont

ROOT = Path(__file__).resolve().parents[1]
PROMPT = "huntassist> "
ANSI = re.compile(r"\x1b\[[0-?]*[ -/]*[@-~]")


def capture(args):
    events, chapters = [], []
    start = time.monotonic()
    env = os.environ.copy()
    env["HUNTASSIST_OLLAMA_MODEL"] = ""  # Explicitly demonstrate labeled fallback.
    env["HUNTASSIST_BROWSER"] = args.browser
    env["PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD"] = "1"
    temp = tempfile.TemporaryDirectory(prefix="huntassist-d02-")
    store = Path(temp.name) / "store"
    base = f"http://127.0.0.1:{args.port}"
    lab_log = tempfile.TemporaryFile()
    lab = subprocess.Popen([args.java, "-jar", args.jar, "lab", "serve", "--port", str(args.port)],
                           cwd=ROOT, env=env, stdout=lab_log, stderr=subprocess.STDOUT)
    process = None
    master = None
    try:
        deadline = time.monotonic() + 180
        while time.monotonic() < deadline:
            if lab.poll() is not None:
                lab_log.seek(0)
                raise RuntimeError("Lab stopped: " + lab_log.read().decode(errors="replace"))
            try:
                with urlopen(base + "/auto", timeout=2) as response:
                    if response.status == 200:
                        break
            except OSError:
                time.sleep(.5)
        else:
            raise RuntimeError("Loopback lab did not become ready")

        preparation = subprocess.run([args.java, "-jar", args.jar, "--store", str(store),
                                      "memory", "import", "samples/memory/xss.json"],
                                     cwd=ROOT, env=env, text=True, capture_output=True, timeout=240)
        if preparation.returncode:
            raise RuntimeError("Synthetic memory import failed: " + preparation.stderr)

        master, slave = pty.openpty()
        process = subprocess.Popen([args.java, "-jar", args.jar, "--store", str(store)],
                                   stdin=slave, stdout=slave, stderr=slave, cwd=ROOT, env=env,
                                   start_new_session=True)
        os.close(slave)
        start = time.monotonic()
        transcript = ""

        def read_to_prompt(timeout=240, eof=False):
            nonlocal transcript
            received = ""
            deadline = time.monotonic() + timeout
            while time.monotonic() < deadline:
                ready, _, _ = select.select([master], [], [], .25)
                if ready:
                    try:
                        chunk = os.read(master, 65536)
                    except OSError as error:
                        if error.errno != errno.EIO:
                            raise
                        chunk = b""
                    if not chunk:
                        if eof:
                            return received
                        raise RuntimeError("Chat ended before its next prompt: " + received[-2000:])
                    value = chunk.decode("utf-8", errors="replace")
                    events.append({"wallSeconds": round(time.monotonic() - start, 3), "output": value})
                    transcript += value
                    received += value
                    if not eof and received.endswith(PROMPT):
                        return received
                if eof and process.poll() is not None:
                    return received
            raise TimeoutError("Chat action timed out: " + received[-2000:])

        def chapter(features, title, command=None, require=(), timeout=300):
            before = len(events)
            wall = time.monotonic() - start
            if command is not None:
                os.write(master, (command + "\n").encode())
            output = read_to_prompt(timeout=timeout, eof=command == "exit")
            for expected in require:
                if expected not in output:
                    raise AssertionError(f"{title}: missing expected actual output {expected!r}: {output}")
            chapters.append({"features": features, "title": title, "command": command,
                             "wallStart": round(wall, 3), "wallEnd": round(time.monotonic() - start, 3),
                             "eventStart": before, "eventEnd": len(events), "output": output})
            print(f"Captured {title} ({chapters[-1]['wallEnd'] - wall:.1f}s)", flush=True)
            save()
            return output

        def save():
            args.transcript.write_text(json.dumps({
                "schemaVersion": 1,
                "captureMethod": "Actual executable Java process connected to a pseudo-terminal; no synthesized output",
                "videoEditing": "Idle waits compressed; actual PTY events replayed in recorded order with progressive scrolling",
                "jarSha256": hashlib.sha256(Path(args.jar).read_bytes()).hexdigest(),
                "target": base, "model": "Disabled explicitly; deterministic fallback is demonstrated",
                "syntheticMemoryImport": preparation.stdout,
                "chapters": chapters, "events": events,
            }, indent=2) + "\n", encoding="utf-8")

        chapter(["F09"], "Start the conversational terminal", require=("HuntAssist chat",))
        chapter(["F01", "F09"], "Refuse a page outside every workspace",
                f"Test {base}/auto for XSS", require=("not included in any workspace",))
        chapter(["F01", "F09", "F13", "F14"], "Add only the exact host and resume the one-URL scan",
                "add it to the scope", require=("No wildcard was added", "Resuming your pending XSS scan", "COMPLETED"),
                timeout=600)
        chapter(["F09", "F13", "F14"], "Retrieve the saved result",
                "show the last result", require=("COMPLETED",))
        chapter(["F09", "F13"], "Reconstruct the exact execution-witness payload",
                "show payloads", require=("Payload sent (terminal-safe display)",))
        chapter(["F10", "F13", "F14"], "Run the CSP-protected synthetic control",
                f"Test {base}/csp?q=hello for XSS", require=("COMPLETED",), timeout=600)
        chapter(["F09", "F10", "F13"], "Do not promote reflection to a confirmed payload",
                "show payloads", require=("No payload in the last scan produced a saved browser execution witness",))
        chapter(["F09", "F10"], "Show the bounded conversation commands", "help",
                require=("I do not run shell commands or code",))
        chapter(["F09", "F10"], "Refuse shell-like input without execution", "echo SHOULD_NOT_EXECUTE && pwd",
                require=("I do not run shell commands or code",))
        chapter(["F10", "F15"], "Clear the chat's ephemeral session", "clear session",
                require=("session file values were cleared",))
        chapter(["F09"], "Exit the conversational terminal", "exit", require=("Goodbye",))
        process.wait(timeout=30)
        if process.returncode:
            raise RuntimeError(f"Chat exited {process.returncode}")
        save()
        return json.loads(args.transcript.read_text())
    finally:
        if process and process.poll() is None:
            process.terminate()
            try:
                process.wait(timeout=10)
            except subprocess.TimeoutExpired:
                process.kill()
        if master is not None:
            os.close(master)
        lab.terminate()
        try:
            lab.wait(timeout=10)
        except subprocess.TimeoutExpired:
            lab.kill()
        lab_log.close()
        temp.cleanup()


def render(args, capture_data):
    """Replay actual PTY events in order, progressively scrolling their exact text."""
    width, height, fps = 1600, 1000, 10
    font = ImageFont.truetype(args.font, 22)
    title_font = ImageFont.truetype(args.font, 29)
    caption_font = ImageFont.truetype(args.font, 18)
    args.preview_dir.mkdir(parents=True, exist_ok=True)
    encoder = subprocess.Popen([args.ffmpeg, "-hide_banner", "-loglevel", "error", "-y",
                                "-f", "rawvideo", "-pix_fmt", "rgb24", "-s", f"{width}x{height}",
                                "-r", str(fps), "-i", "-", "-an", "-c:v", "libx264", "-preset", "veryfast",
                                "-crf", "22", "-pix_fmt", "yuv420p", "-movflags", "+faststart", str(args.output)],
                               stdin=subprocess.PIPE)
    frame_count = 0
    index = []
    terminal = ""
    last_event_time = 0.0

    def make_frame(chapter, wall, status):
        image = Image.new("RGB", (width, height), "#0c1821")
        draw = ImageDraw.Draw(image)
        draw.text((44, 30), "HUNTASSIST  /  D02  /  " + ", ".join(chapter["features"]), font=caption_font, fill="#78e2bd")
        draw.text((44, 69), chapter["title"], font=title_font, fill="#e5edf3")
        draw.text((44, 121), "Actual Java PTY event replay • idle waits compressed • model disabled (explicit fallback)", font=caption_font, fill="#9fb1be")
        draw.rounded_rectangle((32, 168, width-32, 922), radius=12, fill="#101f29", outline="#294754", width=2)
        draw.text((54, 184), f"LOOPBACK SYNTHETIC LAB   |   recorded wall time {wall:.1f}s   |   {status}", font=caption_font, fill="#9fb1be")
        lines = []
        for line in terminal.split("\n"):
            lines.extend(textwrap.wrap(line, width=110, replace_whitespace=False,
                                       drop_whitespace=False, break_long_words=True, break_on_hyphens=False) or [""])
        y = 228
        for line in lines[-26:]:
            color = "#78e2bd" if line.startswith("huntassist>") else "#e5edf3"
            draw.text((54, y), line, font=font, fill=color)
            y += 26
        draw.text((44, 953), "Exact recorded output; event text scrolls progressively for readability. Original wall timing retained in JSON.", font=caption_font, fill="#9fb1be")
        return image

    def show(image, seconds):
        nonlocal frame_count
        count = max(1, round(seconds * fps))
        pixels = image.tobytes()
        for _ in range(count):
            encoder.stdin.write(pixels)
        frame_count += count

    try:
        for chapter in capture_data["chapters"]:
            entry = {"features": chapter["features"], "title": chapter["title"],
                     "startSeconds": frame_count / fps,
                     "actualElapsedSeconds": round(chapter["wallEnd"]-chapter["wallStart"], 3)}
            for event in capture_data["events"][chapter["eventStart"]:chapter["eventEnd"]]:
                wall = event["wallSeconds"]
                gap = max(0, wall-last_event_time)
                if gap > .75:
                    show(make_frame(chapter, last_event_time, f"waiting for program output ({gap:.1f}s idle compressed)"), min(3, gap))
                output = ANSI.sub("", event["output"]).replace("\r\n", "\n").replace("\r", "\n")
                # Preserve event order and all text, including command echo; split only
                # its visual presentation so long returned chunks remain readable.
                for portion in output.splitlines(keepends=True):
                    terminal += portion
                    is_command = chapter["command"] and portion.rstrip() == chapter["command"]
                    seconds = 1.6 if is_command else max(.35, min(1.3, len(portion)/110*.55))
                    show(make_frame(chapter, wall, "replaying recorded output"), seconds)
                last_event_time = wall
            final_frame = make_frame(chapter, chapter["wallEnd"], "command completed; next prompt received" if chapter["command"] != "exit" else "process exited")
            show(final_frame, 5 if chapter["command"] != "exit" else 3)
            final_frame.save(args.preview_dir / f"chapter-{len(index)+1:02d}.png")
            entry["endSeconds"] = frame_count / fps
            index.append(entry)
    finally:
        encoder.stdin.close()
        code = encoder.wait(timeout=180)
    if code:
        raise RuntimeError(f"FFmpeg exited {code}")
    args.index.write_text(json.dumps({"durationSeconds": frame_count/fps,
                                      "captureMethod": capture_data["captureMethod"],
                                      "videoEditing": "Actual PTY events replayed in recorded order; long output events scroll progressively; idle waits limited to 3 seconds; completed output held for reading",
                                      "coverageLimitations": [
                                          "Uses the bundled /auto and /csp loopback fixtures, not a complete Harbor Desk crawl.",
                                          "Local-model use was explicitly disabled; this recording demonstrates the deterministic fallback.",
                                          "The clear-session command is shown with an empty session; this is not evidence of interactive sign-in or authenticated session capture.",
                                          "No audio narration; feature labels and exact terminal output appear on screen.",
                                      ],
                                      "chapters": index}, indent=2)+"\n")
    print(f"Wrote {args.output}: {frame_count/fps:.1f}s", flush=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--java", default="java")
    parser.add_argument("--jar", default="target/huntassist.jar")
    parser.add_argument("--port", type=int, default=8878)
    parser.add_argument("--browser", default="/Applications/Google Chrome.app/Contents/MacOS/Google Chrome")
    parser.add_argument("--font", default="/System/Library/Fonts/Menlo.ttc")
    parser.add_argument("--ffmpeg", default="ffmpeg")
    parser.add_argument("--output", type=Path, default=Path("docs/stage-2/supplemental-cli-demo.mp4"))
    parser.add_argument("--transcript", type=Path, default=Path("docs/stage-2/supplemental-cli-transcript.json"))
    parser.add_argument("--index", type=Path, default=Path("docs/stage-2/supplemental-cli-index.json"))
    parser.add_argument("--preview-dir", type=Path, default=Path("target/conversational-demo-preview"))
    parser.add_argument("--render-only", action="store_true")
    args = parser.parse_args()
    for destination in (args.output, args.transcript, args.index):
        destination.parent.mkdir(parents=True, exist_ok=True)
    captured = json.loads(args.transcript.read_text()) if args.render_only else capture(args)
    render(args, captured)


if __name__ == "__main__":
    main()
