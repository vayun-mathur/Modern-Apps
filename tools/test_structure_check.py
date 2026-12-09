#!/usr/bin/env python3
"""Unit tests for the lines ratchet in structure_check.py (stdlib only).

Run: python3 tools/test_structure_check.py
  or: python3 -m unittest discover -s tools -p 'test_*.py'
"""
import json
import os
import sys
import tempfile
import unittest

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import structure_check as sc  # noqa: E402


class CountedSourceTest(unittest.TestCase):
    def test_extensions_and_segment_exclusions(self):
        exts = [".kt", ".java", ".rs", ".swift"]
        segs = ["third_party", "build", "target"]
        self.assertTrue(sc.is_counted_source("notes/src/test/A.kt", exts, segs))
        self.assertTrue(sc.is_counted_source("apple/App.swift", exts, segs))
        self.assertTrue(sc.is_counted_source("scripts/maps/src/main.rs", exts, segs))
        self.assertFalse(sc.is_counted_source("notes/A.py", exts, segs))
        self.assertFalse(sc.is_counted_source("third_party/x/A.kt", exts, segs))
        self.assertFalse(sc.is_counted_source("notes/build/generated/A.kt", exts, segs))
        self.assertFalse(sc.is_counted_source("maps/target/A.rs", exts, segs))

    def test_count_source_lines(self):
        with tempfile.TemporaryDirectory() as tmp:
            path = os.path.join(tmp, "A.kt")
            with open(path, "wb") as fh:
                fh.write(b"one\ntwo\nthree")
            self.assertEqual(sc.count_source_lines(path), 3)
            with open(path, "wb") as fh:
                fh.write(b"")
            self.assertEqual(sc.count_source_lines(path), 0)


class ModuleMappingTest(unittest.TestCase):
    SETTINGS = """
include(":library")
include(":library:ml")
include(":clock")
include(":clock:wear")
project(":clock:wear").projectDir = file("clock-wear")
include(":communicate")
include(":madeveloper")
"""

    def test_parse_and_longest_match(self):
        modules = sc.parse_module_dirs(self.SETTINGS)
        self.assertEqual(modules["library/ml"], "library/ml")
        self.assertEqual(modules["clock/wear"], "clock-wear")
        self.assertEqual(sc.module_for_path("library/ml/src/A.kt", modules), "library/ml")
        self.assertEqual(sc.module_for_path("library/src/A.kt", modules), "library")
        self.assertEqual(sc.module_for_path("clock-wear/src/A.kt", modules), "clock/wear")
        self.assertEqual(sc.module_for_path("scripts/maps/A.rs", modules), "scripts")
        self.assertEqual(sc.module_for_path("MmTelFeature.java", modules), "(root)")

    def test_excluded_module_matching(self):
        excluded = ["communicate-dev"]
        self.assertTrue(sc.is_excluded_module("communicate-dev", excluded))
        self.assertFalse(sc.is_excluded_module("communicate", excluded))
        self.assertFalse(sc.is_excluded_module("scripts", excluded))
        self.assertFalse(sc.is_excluded_module("madeveloper", excluded))


class TallyTest(unittest.TestCase):
    def test_tally_excludes_only_communicate_dev(self):
        with tempfile.TemporaryDirectory() as tmp:
            def write(relpath, lines):
                path = os.path.join(tmp, relpath)
                os.makedirs(os.path.dirname(path), exist_ok=True)
                with open(path, "w", encoding="utf-8") as fh:
                    fh.write("\n".join("x" for _ in range(lines)) + "\n")

            write("notes/src/A.kt", 3)
            write("communicate-dev/src/B.kt", 5)
            write("scripts/maps/src/C.rs", 2)
            write("notes/build/D.kt", 7)
            budget = sc.default_line_budget()
            modules = {"notes": "notes", "communicate-dev": "communicate-dev"}
            total, per_module, excluded_total, _ = sc.tally_lines(
                tmp,
                ["notes/src/A.kt", "communicate-dev/src/B.kt",
                 "scripts/maps/src/C.rs", "notes/build/D.kt"],
                modules, budget)
            self.assertEqual(total, 5)  # notes (3) + scripts (2)
            self.assertEqual(per_module["notes"], 3)
            self.assertEqual(excluded_total, 5)

    def test_budget_roundtrip(self):
        with tempfile.TemporaryDirectory() as tmp:
            path = os.path.join(tmp, "line-budget.json")
            budget = sc.default_line_budget()
            sc.write_line_budget(budget, 42, {"notes": 42}, path=path)
            loaded, error = sc.load_line_budget(path)
            self.assertIsNone(error)
            self.assertEqual(loaded["baseline_lines"], 42)
            self.assertEqual(loaded["excluded_modules"], ["communicate-dev"])
            with open(path, encoding="utf-8") as fh:
                raw = json.load(fh)
            self.assertIn("communicate-dev", raw["excluded_modules_note"])


class MarkersTest(unittest.TestCase):
    def test_expected_exception_markers_registered(self):
        by_type = {mtype: (kw, pfx) for mtype, kw, pfx in sc.MARKERS}
        self.assertEqual(
            by_type.get("DIALOG_LOCAL"),
            ("DIALOG LOCAL EXCEPTION", "// DIALOG LOCAL EXCEPTION:"),
        )
        self.assertEqual(
            by_type.get("FIXTURE_RELATIVE_TIME"),
            ("FIXTURE RELATIVE-TIME EXCEPTION", "// FIXTURE RELATIVE-TIME EXCEPTION:"),
        )
        self.assertEqual(
            by_type.get("DEAD_CLICK"),
            ("DEAD CLICK EXCEPTION", "// DEAD CLICK EXCEPTION:"),
        )


if __name__ == "__main__":
    unittest.main()
