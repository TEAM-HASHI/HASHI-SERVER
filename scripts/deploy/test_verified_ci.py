from contextlib import redirect_stdout
from io import StringIO
import os
from pathlib import Path
import subprocess
from tempfile import TemporaryDirectory
import unittest
from unittest.mock import patch

import verified_ci


REPO = "team/server"
SHA, TREE, HEAD, MERGE = (digit * 40 for digit in "1234")


def passed(name):
    return {"name": name, "conclusion": "success"}


def shard(name):
    return {
        **passed(f"Test ({name})"),
        "steps": [passed("Build with Gradle"), passed(f"Verify test execution · PR 42 · {MERGE}")],
    }


class VerifiedRunTest(unittest.TestCase):
    def setUp(self):
        self.pr = {
            "number": 42, "merged_at": "2026-12-01", "merge_commit_sha": SHA,
            "base": {"ref": "develop", "repo": {"full_name": REPO}},
            "head": {"sha": HEAD, "repo": {"full_name": REPO}},
        }
        self.run = {
            "id": 77, "run_attempt": 2, "status": "completed", "conclusion": "success",
            "event": "pull_request", "path": ".github/workflows/ci.yml",
            "head_sha": HEAD, "head_repository": {"full_name": REPO},
        }
        self.jobs = [
            shard("domain"), shard("remaining"),
            {**passed("Build and Test"), "steps": [passed("Verify combined test results")]},
        ]
        self.commit = {"sha": MERGE, "tree": {"sha": TREE}, "parents": [{}, {"sha": HEAD}]}
        self.pulls = [self.pr]
        self.runs = [self.run]

    def verify(self, branch="develop"):
        responses = {
            f"repos/{REPO}/commits/{SHA}/pulls": self.pulls,
            f"repos/{REPO}/actions/workflows/ci.yml/runs?event=pull_request&head_sha={HEAD}&per_page=1":
                {"workflow_runs": self.runs},
            f"repos/{REPO}/actions/runs/77/attempts/2/jobs": {"jobs": self.jobs},
            f"repos/{REPO}/git/commits/{MERGE}": self.commit,
        }
        return verified_ci.verified_run(REPO, branch, SHA, TREE, api=responses.__getitem__)

    def test_squash_can_reuse_the_exact_tree(self):
        self.assertEqual(self.verify(), f"https://github.com/{REPO}/actions/runs/77/attempts/2")

    def test_production_requires_a_main_pr(self):
        self.assertIsNone(self.verify("main"))
        self.pr["base"]["ref"] = "main"
        self.assertIsNotNone(self.verify("main"))

    def test_direct_push_ambiguous_merge_and_fork(self):
        for pulls in ([], [self.pr, self.pr], [dict(self.pr, merged_at=None)],
                      [dict(self.pr, merge_commit_sha=HEAD)]):
            self.pulls = pulls
            self.assertIsNone(self.verify())
        self.pulls = [self.pr]
        self.pr["head"]["repo"]["full_name"] = "fork/server"
        self.assertIsNone(self.verify())

    def test_never_search_past_an_ineligible_latest_run(self):
        self.runs = []
        self.assertIsNone(self.verify())
        for field, value in (("status", "in_progress"), ("conclusion", "failure"),
                             ("event", "push"), ("path", "other.yml"), ("head_sha", SHA)):
            with self.subTest(field=field):
                self.runs = [dict(self.run, **{field: value}), self.run]
                self.assertIsNone(self.verify())

    def test_every_build_and_report_must_have_passed(self):
        for job in self.jobs:
            for item in [job, *job["steps"]]:
                with self.subTest(name=item["name"]), patch.dict(item, conclusion="skipped"):
                    self.assertIsNone(self.verify())
        self.jobs.pop(0)
        self.assertIsNone(self.verify())

    def test_reject_old_report_other_pr_or_different_merge(self):
        for name in ("Verify test execution", f"Verify test execution · PR 41 · {MERGE}",
                     f"Verify test execution · PR 42 · {SHA}"):
            self.jobs[0]["steps"][1] = passed(name)
            self.assertIsNone(self.verify())

    def test_reject_changed_tree_or_unrelated_parent(self):
        with patch.dict(self.commit["tree"], sha=SHA):
            self.assertIsNone(self.verify())
        self.commit["parents"][1]["sha"] = SHA
        self.assertIsNone(self.verify())


class DeploymentTest(unittest.TestCase):
    def setUp(self):
        directory = TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.output = Path(directory.name) / "output"
        self.summary = Path(directory.name) / "summary"
        env = patch.dict(os.environ, GITHUB_SHA=SHA, GITHUB_REF_NAME="develop", GITHUB_REPOSITORY=REPO,
                         GITHUB_OUTPUT=str(self.output), GITHUB_STEP_SUMMARY=str(self.summary))
        env.start()
        self.addCleanup(env.stop)

    def test_checkout_mismatch_stops_deployment(self):
        with patch("subprocess.check_output", return_value=f"{HEAD}\n{TREE}"), self.assertRaises(SystemExit):
            verified_ci.main()
        self.assertFalse(self.output.exists())

    def test_write_build_decision_and_summary(self):
        for result in ("https://github.com/team/server/actions/runs/77", None,
                       subprocess.TimeoutExpired("gh", 10), KeyError("jobs")):
            with self.subTest(result=result), patch("subprocess.check_output", return_value=f"{SHA}\n{TREE}"), \
                    patch.object(verified_ci, "verified_run", side_effect=[result]):
                with redirect_stdout(StringIO()):
                    verified_ci.main()
                reuse = isinstance(result, str)
                self.assertEqual(self.output.read_text().splitlines()[-1], "verified=true" if reuse else "verified=false")
                self.assertIn(result if reuse else "full build", self.summary.read_text().splitlines()[-1])
