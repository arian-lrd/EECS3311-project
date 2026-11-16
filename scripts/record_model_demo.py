"""Record genuine local-model planning and browser execution through the typed CLI.

Uses an isolated shell PTY, store, loopback lab, and at most two model plan calls.
All command/output events are retained; the video replays them with compressed idle
waits and progressive scrolling. No application output is synthesized.
"""
import argparse
import errno
import hashlib
import json
import os
import pty
import re
import select
import shlex
import shutil
import signal
import subprocess
import tempfile
import textwrap
import time
from pathlib import Path
from urllib.request import urlopen
from PIL import Image, ImageDraw, ImageFont

ROOT = Path(__file__).resolve().parents[1]
PROMPT = "demo$ "
ANSI = re.compile(r"\x1b\[[0-?]*[ -/]*[@-~]")


def executable_path(value):
    resolved = shutil.which(value)
    if not resolved or not os.access(resolved, os.X_OK):
        raise RuntimeError(f"Executable is missing or not executable: {value}")
    return str(Path(resolved).resolve())


def stop_process_group(process):
    """Stop only this recorder's process group, including unfinished child JVMs."""
    if process is None:
        return
    try:
        os.killpg(process.pid, signal.SIGTERM)
    except ProcessLookupError:
        return
    try:
        process.wait(timeout=10)
    except subprocess.TimeoutExpired:
        try:
            os.killpg(process.pid, signal.SIGKILL)
        except ProcessLookupError:
            pass
        process.wait(timeout=10)


def logged_command(command, work, env, name, timeout=90):
    """Retain exact output even when a bounded preflight/readback fails."""
    process = subprocess.Popen(command, cwd=work, env=env, stdout=subprocess.PIPE,
                               stderr=subprocess.PIPE, start_new_session=True)
    try:
        stdout, stderr = process.communicate(timeout=timeout)
    except subprocess.TimeoutExpired:
        stop_process_group(process)
        stdout, stderr = process.communicate(timeout=10)
        (work / f"{name}.stdout.log").write_bytes(stdout)
        (work / f"{name}.stderr.log").write_bytes(stderr)
        raise TimeoutError(f"{name} did not complete within {timeout}s; diagnostics: {work}")
    finally:
        stop_process_group(process)
    (work / f"{name}.stdout.log").write_bytes(stdout)
    (work / f"{name}.stderr.log").write_bytes(stderr)
    if process.returncode != 0:
        raise RuntimeError(f"{name} exited {process.returncode}; diagnostics: {work}")
    return stdout.decode(errors="replace"), stderr.decode(errors="replace")


def validate_success(plan, run):
    """Require a real witness from a retained model probe, never a fallback/baseline."""
    if plan.get("plannerStatus") not in {"MODEL_COMPILED", "MODEL_PARTIAL"}:
        raise AssertionError("The saved plan did not retain a valid model proposal")
    model_probes = {probe["id"]: probe for probe in plan.get("probes", [])
                    if probe.get("origin") == "MODEL_COMPILED"
                    and probe.get("recipeSpec") and probe.get("referenceIds")
                    and re.fullmatch(r"[a-f0-9]{64}", probe.get("recipeFingerprint", ""))}
    if not model_probes:
        raise AssertionError("No cited, fingerprinted MODEL_COMPILED probe was retained")
    if run.get("planId") != plan.get("id") or run.get("status") != "COMPLETED":
        raise AssertionError("The saved model plan did not finish a COMPLETED browser run")
    baseline = next((item for item in run.get("outcomes", []) if item.get("probeId") == "baseline"), None)
    if not baseline or baseline.get("executed") or baseline.get("outcome") != "REFLECTION_ONLY" \
            or baseline.get("httpStatus") != 200 or baseline.get("requestCount", 0) < 1:
        raise AssertionError("The harmless baseline did not complete as a non-executing reflection")
    witnesses = [item for item in run.get("outcomes", [])
                 if item.get("probeId") in model_probes and item.get("executed") is True
                 and item.get("outcome") == "EXECUTION_OBSERVED" and item.get("httpStatus") == 200
                 and item.get("requestCount", 0) > 0 and item.get("marker")]
    if not witnesses:
        raise AssertionError("No execution witness belongs to a retained MODEL_COMPILED probe")
    return [item["probeId"] for item in witnesses]


def capture(args):
    events, chapters = [], []
    args.run_dir.mkdir(parents=True, exist_ok=True)
    work = Path(tempfile.mkdtemp(prefix="run-", dir=args.run_dir.resolve()))
    print(f"Preserving capture store and diagnostics in {work}", flush=True)
    env = os.environ.copy()
    env.update({"HUNTASSIST_OLLAMA_MODEL": args.model, "HUNTASSIST_BROWSER": args.browser,
                "PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD": "1", "TERM": "dumb", "PS1": PROMPT,
                "PROMPT": PROMPT, "RPROMPT": "", "HISTFILE": "/dev/null"})
    env.pop("ENV", None)
    env.pop("BASH_ENV", None)
    env["ZDOTDIR"] = str(work)
    base = f"http://127.0.0.1:{args.port}"
    process, master, lab, lab_log = None, None, None, None
    start = time.monotonic()
    outcome, runtime, verification = {"captureStatus": "RUNNING"}, {}, {}
    jar_hash = None

    def save():
        data = {
            "schemaVersion": 2,
            "captureMethod": "Actual typed commands and output from a dedicated shell pseudo-terminal; no synthesized program output",
            "videoEditing": "Actual PTY events replayed in recorded order with progressive scrolling and compressed idle waits",
            "jarSha256": jar_hash, "target": base, "configuredModel": args.model,
            "runtime": runtime, "planningAttemptLimit": 2, "outcome": outcome,
            "verificationEvidence": verification, "chapters": chapters, "events": events,
        }
        (work / "capture.json").write_text(json.dumps(data, indent=2)+"\n")
        return data

    try:
        java = executable_path(args.java)
        browser = executable_path(args.browser)
        jar = Path(args.jar).resolve(strict=True)
        with jar.open("rb") as handle:
            jar_hash = hashlib.file_digest(handle, "sha256").hexdigest()
        env["PATH"] = str(Path(java).parent) + os.pathsep + env.get("PATH", "")
        env["HUNTASSIST_BROWSER"] = browser
        runtime.update({"javaExecutable": java, "browserExecutable": browser,
                        "playwrightSkipBrowserDownload": env["PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD"]})
        stdout, stderr = logged_command([java, "-version"], work, env, "java-version", 30)
        runtime["javaVersion"] = (stdout+stderr).strip()
        version = re.search(r'version "(\d+)', runtime["javaVersion"])
        if not version or int(version.group(1)) < 21:
            raise RuntimeError("The capture requires Java 21 or newer")
        stdout, stderr = logged_command([browser, "--version"], work, env, "chrome-version", 30)
        runtime["browserVersion"] = (stdout+stderr).strip()
        stdout, _ = logged_command([
            browser, "--headless=new", "--no-first-run", "--no-default-browser-check",
            "--no-proxy-server", "--disable-background-networking", "--disable-component-update",
            "--disable-sync", "--disable-extensions", f"--user-data-dir={work / 'chrome-preflight-profile'}",
            "--dump-dom", "data:text/html,<title>HuntAssistPreflight</title>"],
            work, env, "chrome-preflight", 60)
        if "<title>HuntAssistPreflight</title>" not in stdout:
            raise RuntimeError("Chrome did not render the local preflight document")
        runtime["browserPreflight"] = "Passed: direct headless Chrome rendered a local data document"
        save()
        (work / "huntassist.jar").symlink_to(jar)
        (work / "samples").symlink_to(ROOT / "samples")
        lab_log = (work / "lab.log").open("wb")
        lab = subprocess.Popen([java, "-jar", str(jar), "lab", "serve", "--port", str(args.port)],
                               cwd=ROOT, env=env, stdout=lab_log, stderr=subprocess.STDOUT,
                               start_new_session=True)
        deadline = time.monotonic() + 180
        while time.monotonic() < deadline:
            if lab.poll() is not None:
                raise RuntimeError("Lab stopped; inspect " + str(work / "lab.log"))
            try:
                with urlopen(base + "/reflect?q=hello", timeout=2) as response:
                    if response.status == 200:
                        break
            except OSError:
                time.sleep(.5)
        else:
            raise RuntimeError("Loopback lab did not become ready")
        with urlopen("http://127.0.0.1:11434/api/tags", timeout=10) as response:
            tags = json.load(response)
        if not any(model.get("name") == args.model for model in tags.get("models", [])):
            raise RuntimeError(f"Required local model {args.model} is not installed")
        master, slave = pty.openpty()
        import fcntl, struct, termios
        fcntl.ioctl(slave, termios.TIOCSWINSZ, struct.pack("HHHH", 40, 150, 0, 0))
        process = subprocess.Popen(["/bin/bash", "--noprofile", "--norc", "-i"], stdin=slave, stdout=slave, stderr=slave,
                                   cwd=work, env=env, start_new_session=True)
        os.close(slave)
        start = time.monotonic()

        def read_prompt(timeout):
            received = ""
            deadline = time.monotonic() + timeout
            while time.monotonic() < deadline:
                ready, _, _ = select.select([master], [], [], .25)
                if not ready:
                    continue
                try:
                    chunk = os.read(master, 65536)
                except OSError as error:
                    if error.errno != errno.EIO:
                        raise
                    chunk = b""
                if not chunk:
                    raise RuntimeError("Shell ended before its next prompt")
                output = chunk.decode("utf-8", errors="replace")
                events.append({"wallSeconds": round(time.monotonic()-start, 3), "output": output})
                received += output
                if ANSI.sub("", received).endswith(PROMPT):
                    return received
            raise TimeoutError("CLI command did not finish: " + received[-2000:])

        def chapter(features, title, command=None, timeout=300, require=()):
            first = len(events)
            wall = time.monotonic()-start
            if command:
                os.write(master, (command+"\n").encode())
            output = read_prompt(timeout)
            chapters.append({"features": features, "title": title, "command": command,
                             "wallStart": round(wall, 3), "wallEnd": round(time.monotonic()-start, 3),
                             "eventStart": first, "eventEnd": len(events), "output": output})
            save()
            for expected in require:
                if expected not in output:
                    raise AssertionError(f"{title}: missing expected output {expected!r}")
            print(f"Captured {title} ({time.monotonic()-start-wall:.1f}s)", flush=True)
            return output

        def persisted_record(name, command):
            stdout, _ = logged_command([java, "-jar", "huntassist.jar", "--store", "demo-store",
                                        "--format", "JSON", *command], work, env, name, 180)
            envelope = json.loads(stdout)
            if envelope.get("status") != "ok" or not isinstance(envelope.get("data"), dict):
                raise AssertionError(f"{name} did not return a successful JSON record")
            (work / f"{name}.json").write_text(json.dumps(envelope["data"], indent=2)+"\n")
            verification[name] = envelope["data"]
            save()
            return envelope["data"]

        chapter(["F06", "F13"], "Start an isolated local-model demonstration")
        chapter(["F06", "F13"], "Verify the configured local model", "printenv HUNTASSIST_OLLAMA_MODEL",
                require=(args.model,))
        chapter(["F13"], "Verify the Java runtime used by the recorded commands", "java -version",
                require=("version",))
        chapter(["F13"], "Verify the browser executable used by HuntAssist", "printenv HUNTASSIST_BROWSER",
                require=(browser,))
        prefix = "java -jar huntassist.jar --store demo-store "
        chapter(["F04", "F13"], "Import only the repository's synthetic XSS memory",
                prefix+"memory import samples/memory/xss.json", require=("xss",))
        output = chapter(["F01", "F13"], "Create an exact-loopback demonstration workspace",
                         prefix+'project create --name "D03 model demonstration" --include 127.0.0.1', require=("127.0.0.1",))
        project = re.search(r"(?m)^id\s+([0-9a-f-]{36})", output).group(1)
        outcome["projectId"] = project
        command = prefix+f"test plan --project {project} --url " + shlex.quote(base+"/reflect?q=hello") + " --parameter q --context HTML_TEXT"
        for attempt in range(1, 3):
            output = chapter(["F05", "F06", "F13"], f"Ask {args.model} to propose a constrained recipe (attempt {attempt})",
                             command, timeout=360, require=("Saved test plan", "Planner:", "No website requests have been sent by planning"))
            status = re.search(r"Planner: ([A-Z_]+)", output).group(1)
            plan = re.search(r"Saved test plan ([0-9a-f-]{36})", output).group(1)
            outcome.update({"planningAttempts": attempt, "plannerStatus": status, "planId": plan})
            save()
            if status in {"MODEL_COMPILED", "MODEL_PARTIAL"} and "Origin: MODEL_COMPILED" in output:
                break
        else:
            raise AssertionError("Neither of the two planning attempts retained a MODEL_COMPILED probe")
        saved_plan = persisted_record("plan", ["test", "show", "--project", project, "--plan", plan])
        output = chapter(["F06", "F13"], "Execute the saved plan and check its unique browser proof",
                         prefix+f"test run --project {project} --plan {plan}", timeout=360,
                         require=("Test run", "Unique browser proof:"))
        outcome.update({"executionWitnessObserved": "Unique browser proof: true" in output,
                        "runId": re.search(r"Test run ([0-9a-f-]{36})", output).group(1),
                        "runStatus": re.search(r"Test run [0-9a-f-]{36} \[([^]]+)\]", output).group(1)})
        save()
        saved_run = persisted_record("run", ["test", "result", "--project", project, "--run", outcome["runId"]])
        outcome["modelWitnessProbeIds"] = validate_success(saved_plan, saved_run)
        outcome["captureStatus"] = "SUCCESS"
        captured = save()
        print("OUTCOME " + json.dumps(outcome), flush=True)
        os.write(master, b"exit\n")
        process.wait(timeout=30)
        args.transcript.write_text(json.dumps(captured, indent=2)+"\n")
        return captured
    except Exception as failure:
        outcome.update({"captureStatus": "FAILED", "failureType": type(failure).__name__,
                        "failure": str(failure)})
        save()
        print(f"Capture failed; previous published artifacts untouched. Diagnostics/store: {work}", flush=True)
        raise
    finally:
        stop_process_group(process)
        if master is not None:
            os.close(master)
        stop_process_group(lab)
        if lab_log:
            lab_log.close()


def render(args, capture_data):
    """Replay actual PTY events in order, progressively scrolling their exact text."""
    width, height, fps = 1600, 1000, 6
    font = ImageFont.truetype(args.font, 22)
    title_font = ImageFont.truetype(args.font, 29)
    caption_font = ImageFont.truetype(args.font, 18)
    command_font = ImageFont.truetype(args.font, 16)
    args.preview_dir.mkdir(parents=True, exist_ok=True)
    frame_directory = args.preview_dir / "frames"
    frame_directory.mkdir(parents=True, exist_ok=True)
    frame_manifest = []
    frame_count = 0
    index = []
    terminal = ""
    last_event_time = 0.0

    def make_frame(chapter, wall, status):
        image = Image.new("RGB", (width, height), "#0c1821")
        draw = ImageDraw.Draw(image)
        draw.text((44, 30), "HUNTASSIST  /  D03  /  " + ", ".join(chapter["features"]), font=caption_font, fill="#78e2bd")
        draw.text((44, 69), chapter["title"], font=title_font, fill="#e5edf3")
        command = "Actual command: " + (chapter["command"] or "start isolated shell")
        for n, line in enumerate(textwrap.wrap(command, width=150)):
            draw.text((44, 111+n*19), line, font=command_font, fill="#78e2bd")
        draw.text((44, 156), "Actual shell PTY replay • idle waits compressed • configured local model: "
                  + capture_data["configuredModel"], font=command_font, fill="#9fb1be")
        draw.rounded_rectangle((32, 190, width-32, 922), radius=12, fill="#101f29", outline="#294754", width=2)
        draw.text((54, 207), f"LOOPBACK SYNTHETIC LAB   |   recorded wall time {wall:.1f}s   |   {status}", font=caption_font, fill="#9fb1be")
        # Apply the PTY's carriage returns and backspaces rather than printing them
        # as artificial lines. Shell readline horizontally scrolls long commands.
        rows, column = [[]], 0
        for character in terminal:
            if character == "\r":
                column = 0
            elif character == "\n":
                rows.append([])
                column = 0
            elif character == "\b":
                column = max(0, column-1)
            elif character >= " ":
                row = rows[-1]
                while len(row) <= column:
                    row.append(" ")
                row[column] = character
                column += 1
        lines = []
        for line in ("".join(row).rstrip() for row in rows):
            lines.extend(textwrap.wrap(line, width=110, replace_whitespace=False,
                                       drop_whitespace=False, break_long_words=True, break_on_hyphens=False) or [""])
        y = 250
        for line in lines[-25:]:
            color = "#78e2bd" if line.startswith("demo$ ") else "#e5edf3"
            draw.text((54, y), line, font=font, fill=color)
            y += 26
        draw.text((44, 953), "Exact recorded output; event text scrolls progressively for readability. Original wall timing retained in JSON.", font=caption_font, fill="#9fb1be")
        return image

    def show(image, seconds):
        nonlocal frame_count
        count = max(1, round(seconds * fps))
        path = frame_directory / f"frame-{len(frame_manifest):05d}.png"
        image.save(path, compress_level=1)
        frame_manifest.append((path.resolve(), count/fps))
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
                output = ANSI.sub("", event["output"])
                # Preserve event order and all text, including command echo; split only
                # its visual presentation so long returned chunks remain readable.
                for portion in output.splitlines(keepends=True):
                    # A raw JSON/table cell can be long; reveal its exact characters
                    # in bounded chunks so wrapping never hides an entire response.
                    pieces = [portion[i:i+110] for i in range(0, len(portion), 110)]
                    for piece in pieces:
                        terminal += piece
                        show(make_frame(chapter, wall, "replaying recorded output"), .35)
                    if chapter["command"] and portion.rstrip() == chapter["command"]:
                        show(make_frame(chapter, wall, "submitted actual CLI command"), 1.2)
                last_event_time = wall
            final_frame = make_frame(chapter, chapter["wallEnd"], "command completed; next shell prompt received")
            show(final_frame, 5 if chapter["command"] != "exit" else 3)
            final_frame.save(args.preview_dir / f"chapter-{len(index)+1:02d}.png")
            entry["endSeconds"] = frame_count / fps
            index.append(entry)
    finally:
        manifest = args.preview_dir / "frames.ffconcat"
        with manifest.open("w") as handle:
            handle.write("ffconcat version 1.0\n")
            for path, seconds in frame_manifest:
                quoted = str(path).replace("'", "'\\''")
                handle.write(f"file '{quoted}'\nduration {seconds:.6f}\n")
            if frame_manifest:
                quoted = str(frame_manifest[-1][0]).replace("'", "'\\''")
                handle.write(f"file '{quoted}'\n")
        if frame_manifest:
            subprocess.run([args.ffmpeg, "-hide_banner", "-loglevel", "error", "-y",
                            "-safe", "0", "-f", "concat", "-i", str(manifest), "-vf", f"fps={fps}",
                            "-c:v", "libx264", "-preset", "veryfast", "-crf", "22", "-pix_fmt", "yuv420p",
                            "-movflags", "+faststart", "-t", str(frame_count/fps), str(args.output)],
                           check=True, timeout=240)
    args.index.write_text(json.dumps({"durationSeconds": frame_count/fps,
                                      "captureMethod": capture_data["captureMethod"],
                                      "configuredModel": capture_data["configuredModel"],
                                      "outcome": capture_data["outcome"],
                                      "videoEditing": "Actual PTY events replayed in recorded order; long output events scroll progressively; idle waits limited to 3 seconds; completed output held for reading",
                                      "coverageLimitations": [
                                          "Uses the bundled /reflect loopback fixture with the known HTML_TEXT parser context.",
                                          "The recorded plan output is authoritative about model use or fallback; configuration alone does not prove model use.",
                                          "No authenticated session or external target was used.",
                                          "No audio narration; feature labels and exact terminal output appear on screen.",
                                      ],
                                      "chapters": index}, indent=2)+"\n")
    print(f"Wrote {args.output}: {frame_count/fps:.1f}s", flush=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--java", default="java")
    parser.add_argument("--jar", default="target/huntassist.jar")
    parser.add_argument("--port", type=int, default=8879)
    parser.add_argument("--model", default="qwen3:4b")
    parser.add_argument("--browser", default="/Applications/Google Chrome.app/Contents/MacOS/Google Chrome")
    parser.add_argument("--font", default="/System/Library/Fonts/Menlo.ttc")
    parser.add_argument("--ffmpeg", default="ffmpeg")
    parser.add_argument("--output", type=Path, default=Path("docs/stage-2/model-cli-demo.mp4"))
    parser.add_argument("--transcript", type=Path, default=Path("docs/stage-2/model-cli-transcript.json"))
    parser.add_argument("--index", type=Path, default=Path("docs/stage-2/model-cli-index.json"))
    parser.add_argument("--preview-dir", type=Path, default=Path("target/model-cli-demo-preview"))
    parser.add_argument("--run-dir", type=Path, default=Path("target/model-demo-runs"),
                        help="Retain each isolated capture store, preflight logs, and partial transcript here")
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--render-only", action="store_true")
    mode.add_argument("--capture-only", action="store_true", help="Capture and validate without encoding a video")
    args = parser.parse_args()
    for path in (args.output, args.transcript, args.index):
        path.parent.mkdir(parents=True, exist_ok=True)
    captured = json.loads(args.transcript.read_text()) if args.render_only else capture(args)
    if not args.capture_only:
        render(args, captured)


if __name__ == "__main__":
    main()
