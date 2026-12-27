"""Prints the results of a build as Markdown for the summary page of the check: tests, work per refresh, new lint findings and the APK size."""
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

MAX_ROWS = 30


def tests(folder):
    total = failed = skipped = 0
    seconds = 0.0
    for path in sorted(folder.glob("*.xml")):
        suite = ET.parse(path).getroot()
        total += int(suite.get("tests", 0))
        failed += int(suite.get("failures", 0)) + int(suite.get("errors", 0))
        skipped += int(suite.get("skipped", 0))
        seconds += float(suite.get("time", 0))
    if not total:
        return "Tests: no results"
    return f"Tests: {total}, failed: {failed}, skipped: {skipped}, {seconds:.0f} s in total"


def cell(text):
    return " ".join(text.split()).replace("|", "\\|").replace("<", "&lt;").replace("`", "'")[:200]


def lint(report):
    if not report.exists():
        return ["Lint: no report"]
    issues = [issue for issue in ET.parse(report).getroot() if not issue.get("id", "").startswith("LintBaseline")]
    new = [issue for issue in issues if issue.get("severity") in ("Warning", "Error", "Fatal")]
    lines = [f"Lint: {len(new)} new findings, {len(issues) - len(new)} notes"]
    if new:
        lines += ["", "| Issue | Place | Message |", "| --- | --- | --- |"]
    for issue in new[:MAX_ROWS]:
        place = issue.find("location")
        where = "" if place is None else f"{Path(place.get('file', '')).name}:{place.get('line', '')}"
        lines.append(f"| {cell(issue.get('id', ''))} | {cell(where)} | {cell(issue.get('message', ''))} |")
    return lines


def work(folder):
    """Rows that WorkPerRefreshTest prints: work|name|count|limit."""
    rows = []
    for path in sorted(folder.glob("*.xml")):
        for line in (ET.parse(path).getroot().findtext("system-out") or "").splitlines():
            parts = line.split("|")
            if len(parts) == 4 and parts[0] == "work":
                rows.append("| " + " | ".join(cell(part) for part in parts[1:]) + " |")
    if not rows:
        return ["Work per refresh: no results"]
    return ["Work per refresh, without root (not a measurement of speed or battery use):", "", "| What | System calls | Limit |", "| --- | --- | --- |", *rows]


def apk(path):
    return f"Debug APK: {path.stat().st_size / 1e6:.2f} MB" if path.exists() else "Debug APK: not built"


def summary(build):
    return "\n".join([
        "## Build results",
        "",
        "- " + tests(build / "test-results/testDebugUnitTest"),
        "- " + apk(build / "outputs/apk/debug/app-debug.apk"),
        "",
        *work(build / "test-results/testDebugUnitTest"),
        "",
        *lint(build / "reports/lint-results-debug.xml"),
    ])


if __name__ == "__main__":
    print(summary(Path(sys.argv[1])))
