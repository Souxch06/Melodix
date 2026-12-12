#!/usr/bin/env python3
"""The block is reproducible and the filter keeps its promises. Usage: test_build_block.py PRISTINE_DECODE"""
import re, subprocess, sys, tempfile, unittest
from pathlib import Path

HERE = Path(__file__).resolve().parent
REPO = HERE.parent.parent
GLASS = REPO / "docs/audits/2026-11-04-preview-historique-glass/css_hacks_glass_complet.css"
PRISTINE = Path(sys.argv[1])
sys.argv = sys.argv[:1]


def code_of(text):
    return re.sub(r"/\*.*?\*/", "", text, flags=re.S)


class Block(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.tmp = Path(tempfile.mkdtemp())
        subprocess.run([sys.executable, str(HERE / "build_block.py"), str(GLASS), str(PRISTINE), str(cls.tmp)],
                       check=True, capture_output=True)
        cls.built = (cls.tmp / "glass_block.css").read_text(encoding="utf8")
        cls.committed = (HERE / "glass_block.css").read_text(encoding="utf8")

    def test_reproducible(self):
        self.assertEqual(self.built, self.committed, "committed block differs from the generator output")

    def test_no_hiding(self):
        self.assertEqual(len(re.findall(r"display\s*:\s*none|visibility\s*:\s*hidden", code_of(self.built))), 0)

    def test_no_layout_on_player(self):
        for sel, body in re.findall(r"([^{}]+)\{([^{}]*)\}", code_of(self.built)):
            if "#sf-fs-player" in sel:
                self.assertFalse(re.search(r"(^|[\s;{])(display|flex[a-z-]*|align-items|justify-content|grid[a-z-]*|row-gap|column-gap|touch-action)\s*:", body), sel)

    def test_section_10_unchanged_except_removed_rule(self):
        self.assertNotIn("#sf-fs-player {\n        display: flex", self.built)
        self.assertIn("Short landscape phone: cap the artwork size only", self.built)

    def test_dropped_rules_are_listed(self):
        report = (self.tmp / "SECTIONS_1_9_REPORT.md").read_text(encoding="utf8")
        dropped = len(re.findall(r"^- `", report, re.M))
        self.assertGreater(dropped, 100)


if __name__ == "__main__":
    unittest.main(verbosity=2)
