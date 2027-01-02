#!/usr/bin/env python3
"""Checks the release workflows: who may publish, and that a failed release can be run again.

    python3 tools/test_release_workflow.py

The shell steps are the workflows' own, run with fake `gh` and `git`.
"""
import os
import pathlib
import re
import subprocess
import tempfile
import unittest

import yaml

ROOT = pathlib.Path(__file__).resolve().parent.parent
ANDROID = yaml.safe_load((ROOT / ".github/workflows/android.yml").read_text())["jobs"]
WINDOWS = yaml.safe_load((ROOT / ".github/workflows/windows-release.yml").read_text())["jobs"]
TAG, SHA = "v1.0.6", "a" * 40


def allowed(job, switch, event, ref, tag):
    """Evaluates a job's `if:`, translated from GitHub's expression syntax."""
    expr = job["if"].strip().removeprefix("${{").removesuffix("}}")
    expr = expr.replace("&&", " and ").replace("||", " or ")
    names = {"vars.PUBLISH_RELEASES": switch, "github.event_name": event, "github.ref": ref, "inputs.tag": tag,
             "needs.build.outputs.published": ""}
    for name, value in names.items():
        expr = re.sub(re.escape(name) + r"\b", lambda _: repr(value), expr)
    return eval(expr.strip(), {"startsWith": str.startswith})


def step(job, name):
    return next(s["run"] for s in job["steps"] if s.get("name") == name)


FAKE_GH = r"""#!/bin/bash
echo "gh $*" >> "$LOG"
case "$2 $*" in
  view*isDraft*) [ -f "$STATE/release" ] && cat "$STATE/release" || exit 1 ;;
  view*assets*) cat "$STATE/assets" ;;
  create*) echo true > "$STATE/release"; [ -z "$FAIL" ] || exit 1 ;;
  delete*) rm "$STATE/release" ;;
  edit*) echo false > "$STATE/release" ;;
esac
"""
FAKE_GIT = r"""#!/bin/bash
echo "git $*" >> "$LOG"
[ "$1" = ls-remote ] && cat "$STATE/remote" 2>/dev/null
exit 0
"""


class Guard(unittest.TestCase):
    def test_who_may_publish(self):
        main, branch, tag = "refs/heads/main", "refs/heads/feature", "refs/tags/" + TAG
        cases = [
            ("true", "workflow_dispatch", main, TAG, True),
            ("true", "workflow_dispatch", branch, TAG, False),
            ("false", "workflow_dispatch", main, TAG, False),
            ("", "workflow_dispatch", main, TAG, False),
            ("true", "workflow_dispatch", main, "", False),
            ("true", "push", tag, "", True),
            ("false", "push", tag, "", False),
            ("true", "push", main, "", False),
            ("true", "pull_request", "refs/pull/22/merge", "", False),
        ]
        for job in (ANDROID["release"], WINDOWS["windows"]):
            for switch, event, ref, asked, expected in cases:
                with self.subTest(switch=switch, event=event, ref=ref, tag=asked):
                    self.assertEqual(allowed(job, switch, event, ref, asked), expected)

    def test_publish_waits_for_both_platforms(self):
        self.assertEqual(ANDROID["windows"]["needs"], "release")
        self.assertEqual(ANDROID["publish"]["needs"], "windows")


class Retry(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.dir = pathlib.Path(tmp.name)
        for name, body in (("gh", FAKE_GH), ("git", FAKE_GIT)):
            (self.dir / name).write_text(body)
            (self.dir / name).chmod(0o755)

    def run_step(self, script, fail=""):
        env = dict(os.environ, PATH=f"{self.dir}:{os.environ['PATH']}", STATE=str(self.dir),
                   LOG=str(self.dir / "log"), GITHUB_OUTPUT=str(self.dir / "output"), FAIL=fail, RELEASE_TAG=TAG, GITHUB_SHA=SHA)
        return subprocess.run(["bash", "-eo", "pipefail", "-c", script], cwd=self.dir, env=env,
                              capture_output=True).returncode

    def log(self):
        return (self.dir / "log").read_text()

    def test_failed_run_leaves_no_tag_and_can_run_again(self):
        draft = step(ANDROID["release"], "Create the draft release")
        self.assertNotEqual(self.run_step(draft, fail="1"), 0)  # upload fails half way
        self.assertEqual(self.run_step(draft), 0)  # same version again
        self.assertIn(f"gh release delete {TAG} --yes", self.log())
        self.assertNotIn("git push", self.log())
        self.assertNotIn("git tag", self.log())
        self.assertNotIn("--cleanup-tag", self.log())

    def test_nothing_else_pushes_a_tag(self):
        for job in list(ANDROID.values()) + list(WINDOWS.values()):
            for s in job.get("steps", []):
                self.assertNotRegex(s.get("run", ""), r"git (push|tag -a)|git .*\btag -a")

    def test_tag_of_a_release_published_by_hand_is_not_published_again(self):
        check = step(ANDROID["build"], "Already published?")
        output = self.dir / "output"
        files = "".join(f"Melodix-1.0.6-{n}\n" for n in
                        ("ARMv8.apk", "ARMv7.apk", "universal.apk", "TV.apk", "Windows.exe", "Windows-Setup.exe"))
        for draft, assets, done in (("false", files, True), ("true", files, False),
                                    ("false", "", False), (None, "", False)):
            with self.subTest(draft=draft, assets=bool(assets)):
                output.write_text("")
                (self.dir / "assets").write_text(assets)
                (self.dir / "release").unlink(missing_ok=True)
                if draft:
                    (self.dir / "release").write_text(draft + "\n")
                self.assertEqual(self.run_step(check), 0)
                self.assertEqual("published=true" in output.read_text(), done)
        self.assertIn("needs.build.outputs.published != 'true'", ANDROID["release"]["if"])

    def test_published_release_or_tag_elsewhere_is_refused(self):
        draft = step(ANDROID["release"], "Create the draft release")
        (self.dir / "release").write_text("false\n")
        self.assertNotEqual(self.run_step(draft), 0)
        (self.dir / "release").unlink()
        (self.dir / "remote").write_text("b" * 40 + f"\trefs/tags/{TAG}\n")
        self.assertNotEqual(self.run_step(draft), 0)
        self.assertNotIn("release create", self.log())
        self.assertNotIn("release delete", self.log())

    def test_published_only_with_all_six_files(self):
        publish = step(ANDROID["publish"], "Publish the draft with its four APKs and two Windows files")
        files = [f"Melodix-1.0.6-{n}" for n in
                 ("ARMv8.apk", "ARMv7.apk", "universal.apk", "TV.apk", "Windows.exe", "Windows-Setup.exe")]
        for missing in files:
            (self.dir / "assets").write_text("".join(f + "\n" for f in files if f != missing))
            self.assertNotEqual(self.run_step(publish), 0, missing)
        self.assertNotIn("release edit", self.log())
        (self.dir / "assets").write_text("".join(f + "\n" for f in files))
        self.assertEqual(self.run_step(publish), 0)
        self.assertIn(f"gh release edit {TAG} --draft=false", self.log())


if __name__ == "__main__":
    unittest.main()
