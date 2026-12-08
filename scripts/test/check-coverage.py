#!/usr/bin/env python3
"""Compare per-module production coverage with the checked-in baseline."""
import json
from pathlib import Path
import sys
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[2]
baseline = json.loads((ROOT / 'scripts/test/coverage-baseline.json').read_text())
failed = False
for module, minimums in baseline.items():
    report = ROOT / module / 'target/site/jacoco/jacoco.xml'
    if not report.is_file():
        print(f'Missing coverage report: {report}', file=sys.stderr)
        failed = True
        continue
    counters = {node.attrib['type']: node.attrib for node in ET.parse(report).getroot().findall('counter')}
    for metric, minimum in minimums.items():
        counter = counters[metric]
        covered = int(counter['covered'])
        total = covered + int(counter['missed'])
        actual = 100 * covered / total if total else 100
        print(f'{module} {metric}: {actual:.2f}% (minimum {minimum:.2f}%)')
        if actual + 0.0001 < minimum:
            failed = True
sys.exit(1 if failed else 0)
