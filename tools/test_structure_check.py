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
include(":notes")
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
        self.assertFalse(sc.is_excluded_module("notes", excluded))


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


class CommentAndTokenTest(unittest.TestCase):
    def test_raw_string_with_trailing_quotes(self):
        # 4 closing quotes in Kotlin raw string = content ending in `"`
        src = 'val a = """hello // not comment"""" // real comment\nval b = 1\n'
        stripped = sc.strip_comments(src)
        self.assertIn('"""hello // not comment""""', stripped)
        self.assertNotIn("real comment", stripped)
        self.assertIn("val b = 1", stripped)

    def test_backtick_identifier_not_stripped(self):
        src = "val `a // b /* c */` = 1 // trailing\n"
        stripped = sc.strip_comments(src)
        self.assertIn("`a // b /* c */`", stripped)
        self.assertNotIn("trailing", stripped)

    def test_multiline_block_comment_preserves_line_boundary(self):
        with tempfile.TemporaryDirectory() as tmp:
            p1 = os.path.join(tmp, "A.kt")
            p2 = os.path.join(tmp, "B.kt")
            with open(p1, "w", encoding="utf-8") as fh:
                fh.write("/* license\n * header\n */ package a.b\nval x = 1\n")
            with open(p2, "w", encoding="utf-8") as fh:
                fh.write("package c.d /* multi\nline */ val x = 1\n")
            self.assertEqual(sc.normalized_tokens(p1), ["val", "x", "=", "1"])
            self.assertEqual(sc.normalized_tokens(p2), ["val", "x", "=", "1"])

    def test_string_whitespace_drift_detected(self):
        with tempfile.TemporaryDirectory() as tmp:
            p1 = os.path.join(tmp, "Phone.kt")
            p2 = os.path.join(tmp, "Wear.kt")
            with open(p1, "w", encoding="utf-8") as fh:
                fh.write('const val PATH = "/a b"\n')
            with open(p2, "w", encoding="utf-8") as fh:
                fh.write('const val PATH = "/a  b"\n')
            self.assertNotEqual(sc.normalized_tokens(p1), sc.normalized_tokens(p2))

    def test_package_line_inside_raw_string_not_dropped(self):
        with tempfile.TemporaryDirectory() as tmp:
            p1 = os.path.join(tmp, "A.kt")
            p2 = os.path.join(tmp, "B.kt")
            with open(p1, "w", encoding="utf-8") as fh:
                fh.write('package foo\nval s = """\npackage inner\n"""\n')
            with open(p2, "w", encoding="utf-8") as fh:
                fh.write('package bar\nval s = """\npackage other\n"""\n')
            self.assertNotEqual(sc.normalized_tokens(p1), sc.normalized_tokens(p2))

    def test_unterminated_string_at_eof(self):
        src = 'val x = "unterminated\\'
        self.assertEqual(sc.strip_comments(src), src)


class StructureEdgeCaseTest(unittest.TestCase):
    def test_parse_module_dirs_ignores_comments_and_handles_multi_arg(self):
        settings = """
// include(":commented")
/* include(":block_commented")
   project(":watch:wear").projectDir = file("wrong-dir") */
include(":alpha", ":beta:sub")
include(":watch:wear")
project(":watch:wear").projectDir = file("watch-wear")
"""
        mods = sc.parse_module_dirs(settings)
        self.assertNotIn("commented", mods)
        self.assertNotIn("block_commented", mods)
        self.assertEqual(mods["alpha"], "alpha")
        self.assertEqual(mods["beta/sub"], "beta/sub")
        self.assertEqual(mods["watch/wear"], "watch-wear")

    def test_load_line_budget_rejects_bool_and_non_list(self):
        with tempfile.TemporaryDirectory() as tmp:
            path = os.path.join(tmp, "budget.json")
            with open(path, "w", encoding="utf-8") as fh:
                json.dump({"baseline_lines": True}, fh)
            _, err = sc.load_line_budget(path)
            self.assertIsNotNone(err)

            with open(path, "w", encoding="utf-8") as fh:
                json.dump({"baseline_lines": 10, "extensions": ".kt"}, fh)
            _, err = sc.load_line_budget(path)
            self.assertIsNotNone(err)

    def test_missing_manifests_return_violations_not_crash(self):
        orig_wear, orig_gen = sc.WEAR_TSV, sc.GENERATED_TSV
        try:
            with tempfile.TemporaryDirectory() as tmp:
                sc.WEAR_TSV = os.path.join(tmp, "missing-wear.tsv")
                sc.GENERATED_TSV = os.path.join(tmp, "missing-gen.tsv")
                self.assertTrue(sc.check_wear())
                self.assertTrue(sc.check_generated())
        finally:
            sc.WEAR_TSV, sc.GENERATED_TSV = orig_wear, orig_gen

    def test_broken_symlink_and_tab_in_exception_reason(self):
        import contextlib, io
        orig_root, orig_exc = sc.ROOT, sc.EXCEPTIONS_TSV
        try:
            with tempfile.TemporaryDirectory() as tmp:
                sc.ROOT = tmp
                sc.EXCEPTIONS_TSV = os.path.join(tmp, "exceptions.tsv")
                os.makedirs(os.path.join(tmp, "app"), exist_ok=True)
                os.symlink(os.path.join(tmp, "does-not-exist.kt"),
                           os.path.join(tmp, "app", "Broken.kt"))
                with open(os.path.join(tmp, "app", "Good.kt"), "w", encoding="utf-8") as fh:
                    fh.write("// TOAST EXCEPTION: reason\twith\ttabs\n")
                rows, total = sc.scan_exceptions()
                self.assertEqual(total, 1)
                self.assertEqual(rows[0][2], "reason with tabs")
                # Malformed count column in exceptions.tsv must not crash check_exceptions
                with open(sc.EXCEPTIONS_TSV, "w", encoding="utf-8") as fh:
                    fh.write("TOAST\tapp/Good.kt\told\tnotanint\n")
                with contextlib.redirect_stdout(io.StringIO()):
                    viols = sc.check_exceptions()
                self.assertTrue(viols)
        finally:
            sc.ROOT, sc.EXCEPTIONS_TSV = orig_root, orig_exc

    def test_main_cli_flags(self):
        import contextlib, io
        with contextlib.redirect_stdout(io.StringIO()):
            self.assertEqual(sc.main(["structure_check.py", "--help"]), 0)
            self.assertEqual(sc.main(["structure_check.py", "--bogus"]), 2)
            self.assertEqual(sc.main(["structure_check.py", "wear", "extra"]), 2)


class GitHooksAndScriptsTest(unittest.TestCase):
    REPO_ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))

    def _make_fake_repo(self, tmp):
        import subprocess
        def git(*args):
            subprocess.check_call(
                ["git", "-C", tmp, *args],
                stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL,
            )
        git("init", "-b", "main")
        git("config", "user.name", "Test")
        git("config", "user.email", "test@example.com")

        settings = """
include(":library")
include(":library:ui")
include(":library:everysync-core")
include(":notes")
include(":calendar")
include(":auto")
include(":auto:protocol")
include(":cast")
include(":cast:protocol")
include(":cast:tv")
include(":home")
include(":home:protocol")
include(":youpipe")
include(":youpipe:extractor")
include(":desktop:notes")
include(":watch")
include(":watch:wear")
project(":watch:wear").projectDir = file("watch-wear")
include(":watch-faces-analog")
project(":watch-faces-analog").projectDir = file("watch-faces/analog")
include(":deadapp")
"""
        with open(os.path.join(tmp, "settings.gradle.kts"), "w", encoding="utf-8") as fh:
            fh.write(settings)

        modules = {
            "library": 'plugins { id("common-conventions-library") }\n',
            "library/ui": 'plugins { id("common-conventions-library") }\n',
            "library/everysync-core": 'plugins { id("common-conventions-kmp") }\n',
            "notes": 'plugins { id("common-conventions-app") }\n',
            "calendar": 'plugins { id("common-conventions-app") }\n',
            "auto": 'plugins { id("common-conventions-app") }\n',
            "auto/protocol": 'plugins { id("common-conventions-library") }\n',
            "cast": 'plugins { id("common-conventions-app") }\n',
            "cast/protocol": 'plugins { id("common-conventions-library") }\n',
            "cast/tv": 'plugins { id("common-conventions-app") }\n',
            "home": 'plugins { id("common-conventions-app") }\n',
            "home/protocol": 'plugins { id("common-conventions-library") }\n',
            "youpipe": 'plugins { id("common-conventions-app") }\n',
            "youpipe/extractor": 'plugins { id("common-conventions-jvm") }\n',
            "desktop/notes": 'plugins { id("common-conventions-jvm") }\n',
            "watch": 'plugins { id("common-conventions-app") }\n',
            "watch-wear": 'plugins { id("common-conventions-wear") }\n',
            "watch-faces/analog": 'plugins { alias(libs.plugins.android.application) }\n',
            "deadapp": 'plugins { id("common-conventions-app") }\n',
        }
        for mdir, content in modules.items():
            full = os.path.join(tmp, mdir)
            os.makedirs(os.path.join(full, "src"), exist_ok=True)
            with open(os.path.join(full, "build.gradle.kts"), "w", encoding="utf-8") as fh:
                fh.write(content)
            with open(os.path.join(full, "src", "Init.kt"), "w", encoding="utf-8") as fh:
                fh.write("// init\n")

        log_path = os.path.join(tmp, "gradlew.log")
        gradlew = os.path.join(tmp, "gradlew")
        with open(gradlew, "w", encoding="utf-8") as fh:
            fh.write(f"#!/bin/bash\nprintf '%s\\n' \"$*\" >> {log_path!r}\n")
        os.chmod(gradlew, 0o755)
        git("add", ".")
        git("commit", "-m", "init")
        return git, log_path

    def _run_hook(self, tmp, hook_name, stdin_data=""):
        import subprocess
        hook = os.path.join(self.REPO_ROOT, ".githooks", hook_name)
        res = subprocess.run(
            ["bash", hook, "origin", "https://example.invalid/repo.git"],
            cwd=tmp, input=stdin_data, text=True, capture_output=True,
        )
        return res

    def test_pre_commit_nested_remapped_renamed_deleted_and_jvm_kmp(self):
        with tempfile.TemporaryDirectory() as tmp:
            git, log_path = self._make_fake_repo(tmp)
            # Stage edits across every tricky module category + space-named file
            touches = [
                "library/src/Base.kt",
                "auto/protocol/src/Proto.kt",
                "cast/protocol/src/Proto.kt",
                "cast/tv/src/Tv.kt",
                "home/protocol/src/Proto.kt",
                "watch-wear/src/Wear.kt",
                "watch-faces/analog/src/Face.kt",
                "desktop/notes/src/Main.kt",
                "youpipe/extractor/src/Ext.kt",
                "library/everysync-core/src/Core.kt",
                "notes/src/File With Spaces.kt",
            ]
            for relp in touches:
                with open(os.path.join(tmp, relp), "w", encoding="utf-8") as fh:
                    fh.write("// edit\n")
                git("add", relp)
            # Cross-module rename: notes/src/Init.kt -> calendar/src/Moved.kt
            git("mv", "notes/src/Init.kt", "calendar/src/Moved.kt")
            # Delete an entire module (must be skipped cleanly)
            git("rm", "-r", "deadapp")

            res = self._run_hook(tmp, "pre-commit")
            self.assertEqual(res.returncode, 0, res.stderr)
            with open(log_path, encoding="utf-8") as fh:
                invoked = fh.read().strip().split()
            tasks = [t for t in invoked if t.startswith(":")]
            expected = sorted([
                ":library:lint",
                ":auto:protocol:lint",
                ":cast:protocol:lint",
                ":cast:tv:lintVitalRelease",
                ":home:protocol:lint",
                ":watch:wear:lintVitalRelease",
                ":watch-faces-analog:lintVitalRelease",
                ":notes:lintVitalRelease",
                ":calendar:lintVitalRelease",
            ])
            self.assertEqual(sorted(tasks), expected)

    def test_pre_push_initial_push_and_branch_delete(self):
        import subprocess
        with tempfile.TemporaryDirectory() as tmp:
            git, log_path = self._make_fake_repo(tmp)
            sha = subprocess.check_output(
                ["git", "-C", tmp, "rev-parse", "HEAD"], text=True
            ).strip()
            zero = "0" * 40
            # Branch deletion must be a no-op
            res = self._run_hook(tmp, "pre-push", f"refs/heads/main {zero} refs/heads/main {sha}\n")
            self.assertEqual(res.returncode, 0, res.stderr)
            self.assertFalse(os.path.exists(log_path))
            # Initial push (remote_sha == zero) must inspect pushed tree, not working tree
            res = self._run_hook(tmp, "pre-push", f"refs/heads/main {sha} refs/heads/main {zero}\n")
            self.assertEqual(res.returncode, 0, res.stderr)
            self.assertTrue(os.path.exists(log_path))
            with open(log_path, encoding="utf-8") as fh:
                invoked = fh.read()
            self.assertIn(":auto:protocol:lint", invoked)
            self.assertIn(":watch:wear:lintVitalRelease", invoked)
            self.assertNotIn(":desktop:notes:", invoked)
            self.assertNotIn(":library:everysync-core:", invoked)

    def test_search_and_analyze_and_dry_runs(self):
        import subprocess
        # ./search on Linux must work with rg (no --path-separator=// crash) and remapped modules
        r = subprocess.run(
            ["./search", "DB_NAME", "-m", "notes", "-p", "data"],
            cwd=self.REPO_ROOT, text=True, capture_output=True,
        )
        self.assertEqual(r.returncode, 0, r.stderr)
        self.assertIn("DB_NAME", r.stdout)

        r = subprocess.run(
            ["./search", "package", "-m", "watch:wear", "--max", "3"],
            cwd=self.REPO_ROOT, text=True, capture_output=True,
        )
        self.assertEqual(r.returncode, 0, r.stderr)
        self.assertIn("=== watch-wear ===", r.stdout)

        # ./analyze must be executable and emit one line per module
        r = subprocess.run(
            ["./analyze", "module", "-m", "backup"],
            cwd=self.REPO_ROOT, text=True, capture_output=True,
        )
        self.assertEqual(r.returncode, 0, r.stderr)
        lines = [ln for ln in r.stdout.splitlines() if ln.strip()]
        self.assertGreaterEqual(len(lines), 3)
        self.assertTrue(any(ln.startswith("backup ") for ln in lines))

        # ./test --dry-run must use dev variant for libraries, jvmTest for KMP, test for JVM
        r = subprocess.run(
            ["./test", "--dry-run", "--no-coverage", "--unit-only",
             "library/format", "library/everysync-core", "desktop/notes"],
            cwd=self.REPO_ROOT, text=True, capture_output=True,
        )
        self.assertEqual(r.returncode, 0, r.stderr)
        self.assertIn(":library:format:testDevUnitTest", r.stdout)
        self.assertIn(":library:everysync-core:jvmTest", r.stdout)
        self.assertIn(":desktop:notes:test", r.stdout)
        self.assertNotIn("testDebugUnitTest", r.stdout)

        # ./test --dry-run --instrumented-only on library uses dev, not debug
        r = subprocess.run(
            ["./test", "--dry-run", "--instrumented-only", "library/map"],
            cwd=self.REPO_ROOT, text=True, capture_output=True,
        )
        self.assertEqual(r.returncode, 0, r.stderr)
        self.assertIn(":library:map:assembleDev :library:map:assembleDevAndroidTest", r.stdout)
        self.assertNotIn("assembleDebug", r.stdout)

        # ./test --dry-run --device missing must NOT fall through to emulator
        r = subprocess.run(
            ["./test", "--dry-run", "--instrumented-only", "--device", "NONEXISTENT_SERIAL_XYZ", "library/map"],
            cwd=self.REPO_ROOT, text=True, capture_output=True,
        )
        self.assertEqual(r.returncode, 0, r.stderr)
        self.assertIn("no connected device matching 'NONEXISTENT_SERIAL_XYZ'", r.stdout)
        self.assertNotIn("Would ensure the Medium_Phone emulator", r.stdout)

        # ./install --dry-run 9 backup
        r = subprocess.run(
            ["./install", "--dry-run", "9", "backup"],
            cwd=self.REPO_ROOT, text=True, capture_output=True,
        )
        self.assertEqual(r.returncode, 0, r.stderr)
        self.assertIn(":backup:assembleRelease", r.stdout)


class CommentPolicyTest(unittest.TestCase):
    def test_toml_comments_ignores_strings(self):
        clean = (
            'color = "#ffffff"\n'
            'desc = "issue (#873) with escaped \\" # quote"\n'
            "url = 'https://example.com/#section'\n"
            'multi = """\n# not a comment\n"quoted" # still string\n""""\n'
            "lit_multi = '''\n# also not a comment\n''''\n"
        )
        self.assertEqual(sc.find_toml_comments(clean), [])

        dirty = (
            'color = "#112233"\n'
            "# full line comment\n"
            'name = "app" # trailing comment\n'
        )
        self.assertEqual(
            sc.find_toml_comments(dirty),
            [(2, "# full line comment"), (3, "# trailing comment")],
        )

    def test_xml_comments_ignores_cdata_pi_and_attrs(self):
        clean = (
            '<?xml version="1.0" encoding="utf-8"?>\n'
            '<resources>\n'
            '    <color name="bg">#FFFFFF</color>\n'
            '    <item attr="<!-- not a comment -->"><![CDATA[<!-- also not -->]]></item>\n'
            '</resources>\n'
        )
        self.assertEqual(sc.find_xml_comments(clean), [])

        dirty = (
            '<?xml version="1.0" encoding="utf-8"?>\n'
            '<!-- line 2 comment -->\n'
            '<resources>\n'
            '    <!-- multi\nline -->\n'
            '</resources>\n'
        )
        hits = sc.find_xml_comments(dirty)
        self.assertEqual([ln for ln, _ in hits], [2, 4])

    def test_target_filtering(self):
        self.assertEqual(sc.is_no_comment_target("gradle/libs.versions.toml"), "toml")
        self.assertEqual(sc.is_no_comment_target("Cargo.toml"), "toml")
        self.assertEqual(sc.is_no_comment_target("app/src/main/AndroidManifest.xml"), "xml")
        self.assertEqual(sc.is_no_comment_target("app/src/main/res/values/themes.xml"), "xml")
        self.assertIsNone(sc.is_no_comment_target("app/src/main/res/values/strings.xml"))
        self.assertIsNone(sc.is_no_comment_target("app/src/main/res/values-es/strings.xml"))
        self.assertIsNone(sc.is_no_comment_target("third_party/foo/Cargo.toml"))
        self.assertIsNone(sc.is_no_comment_target("third_party/foo/bar.xml"))
        self.assertIsNone(sc.is_no_comment_target("notes/build/generated/foo.xml"))

    def test_check_comments_integration(self):
        import contextlib, io, subprocess
        with tempfile.TemporaryDirectory() as tmp:
            def git(*args):
                subprocess.check_call(
                    ["git", "-C", tmp, *args],
                    stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL,
                )

            def write(relp, body):
                full = os.path.join(tmp, relp)
                os.makedirs(os.path.dirname(full), exist_ok=True)
                with open(full, "w", encoding="utf-8", newline="\n") as fh:
                    fh.write(body)

            git("init", "-b", "main")
            write("clean.toml", 'color = "#abcdef"\n')
            write("res/values/strings.xml", '<?xml version="1.0"?>\n<!-- allowed -->\n<resources/>\n')
            write("third_party/crate/Cargo.toml", "# vendored comment allowed\n[package]\n")
            write("dirty.toml", "# forbidden\n[package]\n")
            write("res/values/themes.xml", '<?xml version="1.0"?>\n<!-- forbidden -->\n<resources/>\n')
            git("add", ".")
            with contextlib.redirect_stdout(io.StringIO()):
                viols = sc.check_comments(root=tmp)
            self.assertEqual(len(viols), 2)
            self.assertTrue(any("dirty.toml:1:" in v for v in viols))
            self.assertTrue(any("res/values/themes.xml:2:" in v for v in viols))


if __name__ == "__main__":
    unittest.main()
