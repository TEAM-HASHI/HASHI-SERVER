"""Check one Gradle test shard and save test identities without suite logs."""

import json
from pathlib import Path
import re
import sys
import xml.etree.ElementTree as ET


def print_failure_types(case, failure):
    class_name = case.attrib["classname"]
    stack = failure.text or ""
    frame = re.search(rf"\bat\s+{re.escape(class_name)}\.([^\s.(]+)\(", stack)
    method = frame.group(1) if frame else "<unknown-method>"
    print(f"Failed test: {class_name}#{method}")
    identifier = r"[A-Za-z_$][A-Za-z0-9_$]*"
    pattern = rf"^(?:Caused by:\s+)?({identifier}(?:\.{identifier})+)(?::|$)"
    matches = (re.match(pattern, line.strip()) for line in stack.splitlines())
    for name in list(dict.fromkeys(match[1] for match in matches if match))[:8]:
        print(f"Failure type: {name}")


def write_manifest(report_dir, output):
    manifest = {}
    invalid_reports = []
    for report in sorted(report_dir.glob("TEST-*.xml")):
        suite = ET.parse(report).getroot()
        cases = suite.findall("testcase")
        for case in cases:
            for failure in [*case.findall("failure"), *case.findall("error")]:
                print_failure_types(case, failure)
        if (not cases or len(cases) != int(suite.attrib["tests"])
                or any(int(suite.attrib[key]) for key in ("failures", "errors", "skipped"))):
            invalid_reports.append(report.name)
        manifest[report.stem.removeprefix("TEST-")] = sorted(
            (case.attrib["classname"], case.attrib["name"]) for case in cases
        )

    if not manifest:
        raise SystemExit("Test reports are missing")
    if invalid_reports:
        raise SystemExit("Missing, failed or skipped tests in " + ", ".join(invalid_reports))
    output.write_text(json.dumps(manifest, ensure_ascii=False), encoding="utf-8")
    print(f"Test suites: {len(manifest)}, tests: {sum(map(len, manifest.values()))}, failures/errors/skips: 0")


if __name__ == "__main__":
    write_manifest(Path(sys.argv[1]), Path(sys.argv[2]))
