"""cd-dev가 마지막으로 dev 서버에 배포한 develop 커밋을 찾는다.

workflow run 목록은 최신 attempt의 결론만 보여 주므로 `status=success`만으로는 부족하다.
- 성공한 배포를 다시 실행(re-run)했다가 실패하면 그 run은 성공 목록에서 빠지지만, 첫 attempt는
  이미 dev DB에 migration을 적용했다.
- 배포 단계(`Deploy to EC2`)까지 갔다가 헬스 체크 등에서 실패한 attempt도 migration을 적용했을 수 있다.
  (순서 검사에 막힌 attempt는 배포 단계가 건너뛰어지므로 여기에 해당하지 않는다.)
그래서 run마다 attempt를 최신부터 확인해, 성공했거나 배포 단계를 시작한 가장 최근 run의 커밋을 돌려준다.

사용법: GH_TOKEN=... python3 last_deployed_sha.py <owner/repo>
그런 배포가 최근 run에 없으면 아무것도 출력하지 않는다. API 호출이 실패하면 0이 아닌 코드로 끝난다.
"""
from __future__ import annotations

import json
import subprocess
import sys
from typing import Callable, Optional

WORKFLOW = "cd-dev.yml"
BRANCH = "develop"
PAGE_SIZE = 50
DEPLOY_STEP = "Deploy to EC2"

# (run id, attempt) → 그 attempt가 dev 서버를 바꿨을 수 있는지
AttemptDeployed = Callable[[int, int], bool]


def choose_deployed_sha(runs: list[dict], attempt_deployed: AttemptDeployed) -> Optional[str]:
    """최신순으로 run을 보며, 성공했거나 배포 단계를 시작한 attempt가 있는 첫 run의 head_sha를 고른다."""
    for run in sorted(runs, key=lambda r: r["created_at"], reverse=True):
        if run.get("conclusion") == "success":
            return run["head_sha"]
        latest_attempt = int(run.get("run_attempt") or 1)
        for attempt in range(latest_attempt, 0, -1):
            if attempt_deployed(run["id"], attempt):
                return run["head_sha"]
    return None


def deploy_started(attempt: dict, jobs: list[dict]) -> bool:
    if attempt.get("conclusion") == "success":
        return True
    for job in jobs:
        for step in job.get("steps", []):
            if step.get("name") == DEPLOY_STEP and step.get("conclusion") not in (None, "skipped"):
                return True
    return False


def gh_api(path: str) -> dict:
    output = subprocess.run(["gh", "api", path], check=True, capture_output=True, text=True).stdout
    return json.loads(output)


def main(argv: list[str]) -> int:
    if len(argv) != 1:
        print(__doc__, file=sys.stderr)
        return 2
    repository = argv[0]
    runs = gh_api(
        f"repos/{repository}/actions/workflows/{WORKFLOW}/runs?branch={BRANCH}&per_page={PAGE_SIZE}"
    )["workflow_runs"]

    def attempt_deployed(run_id: int, attempt: int) -> bool:
        base = f"repos/{repository}/actions/runs/{run_id}/attempts/{attempt}"
        return deploy_started(gh_api(base), gh_api(f"{base}/jobs")["jobs"])

    sha = choose_deployed_sha(runs, attempt_deployed)
    if sha:
        print(sha)
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
