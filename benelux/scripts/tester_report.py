"""Fail closed on missing mandatory JUnit results; no AI or external services."""
import argparse
import json
import os
from pathlib import Path
import re
import xml.etree.ElementTree as ET


def evaluate(results, manifest, execution, build):
    required = json.loads(manifest.read_text(encoding="utf-8"))["required"]
    if not required or len(required) != len(set(required)):
        raise ValueError("Verplichte controlelijst is leeg of bevat dubbelen")
    observed = {}
    problems = []
    files = sorted(results.glob("TEST-*.xml"))
    if not files:
        problems.append("Geen testresultaten ontvangen")
    for path in files:
        try:
            root = ET.parse(path).getroot()
            suites = [root] if root.tag == "testsuite" else list(root.iter("testsuite"))
            if not suites:
                raise ValueError("Geen testsuite")
            for suite in suites:
                cases = list(suite.findall("testcase"))
                if int(suite.get("tests", -1)) != len(cases):
                    problems.append("Onvolledig rapport: " + path.name)
                if any(int(suite.get(k, 0)) for k in ("failures", "errors", "skipped")):
                    problems.append("Mislukte of overgeslagen controles: " + path.name)
                for case in cases:
                    name = case.get("name", "")
                    method = re.sub(r"\[.*$", "", name)
                    key = case.get("classname", "") + "#" + method
                    status = "geslaagd"
                    if case.find("skipped") is not None:
                        status = "niet getest"
                    if case.find("failure") is not None or case.find("error") is not None:
                        status = "mislukt"
                    observed.setdefault(key, []).append(status)
        except (ET.ParseError, ValueError, OSError) as exc:
            problems.append("Onleesbaar rapport: " + path.name + " (" + type(exc).__name__ + ")")
    rows = []
    for key in sorted(set(required) | set(observed)):
        states = observed.get(key, [])
        status = "niet getest" if not states else "mislukt" if "mislukt" in states else "niet getest" if "niet getest" in states else "geslaagd"
        rows.append({"controle": key, "status": status, "uitvoeringen": len(states), "verplicht": key in required})
    if execution != "success":
        problems.append("Testuitvoering: " + execution)
    if build != "success":
        problems.append("Debug-APK bouwen: " + build)
    if any(row["status"] != "geslaagd" for row in rows):
        problems.append("Niet alle controles zijn geslaagd")
    return {"status": "geslaagd" if not problems else "geblokkeerd" if not observed else "mislukt", "commit": os.environ.get("GITHUB_SHA", "lokaal"), "run": os.environ.get("GITHUB_RUN_ID", "lokaal"), "problemen": problems, "controles": rows, "nog_niet_getest": ["Echte bonfoto via ML Kit naar opgeslagen producten", "Bediening op emulator of telefoon", "Installatie-update en werkelijk beëindigen appproces", "Camera, machtigingen en prestaties op echte telefoon"]}


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--results", type=Path, default=Path("app/build/test-results/testDebugUnitTest"))
    parser.add_argument("--manifest", type=Path, default=Path(__file__).with_name("required_tests.json"))
    parser.add_argument("--output", type=Path, default=Path("app/build/tester"))
    parser.add_argument("--execution", default="unknown")
    parser.add_argument("--build", default="unknown")
    args = parser.parse_args()
    try:
        report = evaluate(args.results, args.manifest, args.execution, args.build)
    except (ValueError, KeyError, TypeError, OSError) as exc:
        report = {"status": "geblokkeerd", "problemen": ["Controlelijst of resultaten ongeldig: " + type(exc).__name__], "controles": [], "nog_niet_getest": []}
    args.output.mkdir(parents=True, exist_ok=True)
    (args.output / "rapport.json").write_text(json.dumps(report, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    lines = ["# Boodschappen tester — " + report["status"], "", "Dit rapport betreft lokale tests/Robolectric en de debug-build; geen volledige appgoedkeuring.", "", "Commit: `" + report.get("commit", os.environ.get("GITHUB_SHA", "onbekend")) + "`", ""]
    lines.extend("- " + p for p in report["problemen"])
    lines += ["", "## Nog niet getest", ""] + ["- " + p for p in report["nog_niet_getest"]]
    lines += ["", "## Controles", "", "| Controle | Uitslag | Uitvoeringen |", "| --- | --- | --- |"]
    lines += ["| `" + row["controle"] + "` | " + row["status"] + " | " + str(row["uitvoeringen"]) + " |" for row in report["controles"]]
    markdown = "\n".join(lines) + "\n"
    (args.output / "rapport.md").write_text(markdown, encoding="utf-8")
    if os.environ.get("GITHUB_STEP_SUMMARY"):
        with open(os.environ["GITHUB_STEP_SUMMARY"], "a", encoding="utf-8") as summary:
            summary.write(markdown)
    print("Tester: " + report["status"])
    return 0 if report["status"] == "geslaagd" else 1


if __name__ == "__main__":
    raise SystemExit(main())
