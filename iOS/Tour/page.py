"""One page of the walk: what went wrong, why the app crashed if it did, and the pictures, made small enough to send."""
import base64, html, json, pathlib, re, subprocess

here = pathlib.Path(__file__).parent
log = (here.parent / "build.log").read_text(errors="replace") if (here.parent / "build.log").exists() else ""
notes = sorted(set(re.findall(r"(?:Tour\.swift:\d+: error: .*|Fatal error: .*|Test Case .* (?:passed|failed) .*)", log)))
for report in pathlib.Path.home().glob("Library/Logs/DiagnosticReports/TwoBalloons*.ips"):
    crash = json.loads(report.read_text().split("\n", 1)[1])
    thread = next(t for t in crash["threads"] if t.get("triggered"))
    notes.append("Crash: " + json.dumps([crash.get("exception"), crash.get("asi")]))
    notes += ["    " + f.get("symbol", "?") + f" {f.get('sourceFile', '')}:{f.get('sourceLine', '')}" for f in thread["frames"][:25]]
page = ["<!doctype html><meta charset=utf-8><title>TwoBalloons</title><style>body{font:14px system-ui;margin:16px}figure{display:inline-block;margin:6px;vertical-align:top}img{height:640px;border:1px solid #8886}</style>",
        "<pre>" + html.escape("\n".join(notes)) + "</pre>"]
for shot in sorted((here / "shots").glob("*.png")):
    small = shot.with_suffix(".jpg")
    subprocess.run(["sips", "-Z", "1300", "-s", "format", "jpeg", str(shot), "--out", str(small)], check=True, capture_output=True)
    page.append(f"<figure><figcaption>{html.escape(shot.stem)}</figcaption><img src='data:image/jpeg;base64,{base64.b64encode(small.read_bytes()).decode()}'></figure>")
(here / "tour.html").write_text("\n".join(page))
