import unittest

from last_deployed_sha import choose_deployed_sha, deploy_started


def run(run_id, sha, created_at, conclusion, attempt=1):
    return {"id": run_id, "head_sha": sha, "created_at": created_at, "conclusion": conclusion, "run_attempt": attempt}


def deployed(*pairs):
    return lambda run_id, attempt: (run_id, attempt) in pairs


class ChooseDeployedShaTest(unittest.TestCase):
    def test_latest_successful_run(self):
        runs = [
            run(1, "p", "2026-12-01T00:00:00Z", "success"),
            run(2, "a", "2026-12-02T00:00:00Z", "success"),
            run(3, "blocked", "2026-12-03T00:00:00Z", "failure"),
        ]
        self.assertEqual(choose_deployed_sha(runs, deployed()), "a")

    def test_rerun_failure_still_counts_earlier_successful_attempt(self):
        # A가 V61을 배포한 뒤 다시 실행했다가 실패했다. 기준은 여전히 A여야 한다.
        runs = [
            run(1, "p", "2026-12-01T00:00:00Z", "success"),
            run(2, "a", "2026-12-02T00:00:00Z", "failure", attempt=2),
        ]
        self.assertEqual(choose_deployed_sha(runs, deployed((2, 1))), "a")

    def test_failure_after_deploy_step_started_counts(self):
        runs = [
            run(1, "p", "2026-12-01T00:00:00Z", "success"),
            run(2, "a", "2026-12-02T00:00:00Z", "failure"),
        ]
        self.assertEqual(choose_deployed_sha(runs, deployed((2, 1))), "a")

    def test_run_blocked_before_deploy_is_not_counted(self):
        runs = [
            run(1, "p", "2026-12-01T00:00:00Z", "success"),
            run(2, "blocked", "2026-12-02T00:00:00Z", "failure", attempt=2),
        ]
        self.assertEqual(choose_deployed_sha(runs, deployed()), "p")

    def test_no_deployment(self):
        self.assertIsNone(choose_deployed_sha([run(1, "x", "2026-12-01T00:00:00Z", "failure")], deployed()))


class DeployStartedTest(unittest.TestCase):
    def jobs(self, conclusion):
        return [{"steps": [{"name": "Build with Gradle", "conclusion": "success"},
                           {"name": "Deploy to EC2", "conclusion": conclusion}]}]

    def test_successful_attempt(self):
        self.assertTrue(deploy_started({"conclusion": "success"}, []))

    def test_failed_in_deploy_step(self):
        self.assertTrue(deploy_started({"conclusion": "failure"}, self.jobs("failure")))

    def test_deploy_step_skipped_or_not_reached(self):
        self.assertFalse(deploy_started({"conclusion": "failure"}, self.jobs("skipped")))
        self.assertFalse(deploy_started({"conclusion": None}, self.jobs(None)))


if __name__ == "__main__":
    unittest.main()
