"""Reuse successful PR tests only for the identical merge tree. Read metadata only."""

import json
import os
import re
import subprocess
import sys


def gh_api(path):
    result = subprocess.run(
        ["gh", "api", path], check=True, capture_output=True, text=True, timeout=10
    )
    return json.loads(result.stdout)


def tested_merge(jobs, number):
    """Both shards must have verified reports for the same PR merge commit in this attempt."""
    steps = {
        job["name"]: [step["name"] for step in job["steps"] if step["conclusion"] == "success"]
        for job in jobs if job["conclusion"] == "success"
    }
    if "Verify combined test results" not in steps.get("Build and Test", []):
        return None

    report = re.compile(rf"Verify test execution · PR {number} · ([0-9a-f]{{40}})")
    commits = set()
    for name in ("Test (domain)", "Test (remaining)"):
        passed = steps.get(name, [])
        matches = [match[1] for step in passed if (match := report.fullmatch(step))]
        if "Build with Gradle" not in passed or len(matches) != 1:
            return None
        commits.add(matches[0])
    return commits.pop() if len(commits) == 1 else None


def verified_run(repository, branch, sha, tree, api=gh_api):
    root = f"repos/{repository}"
    pulls = api(f"{root}/commits/{sha}/pulls")
    merged = [
        pr for pr in pulls
        if pr["merged_at"] and pr["merge_commit_sha"] == sha
        and pr["base"]["ref"] == branch and pr["base"]["repo"]["full_name"] == repository
        and pr["head"]["repo"] and pr["head"]["repo"]["full_name"] == repository
    ]
    if len(merged) != 1:
        return None

    pr = merged[0]
    head = pr["head"]["sha"]
    # The Actions run head identifies the PR branch, not the checked-out merge result.
    runs = api(f"{root}/actions/workflows/ci.yml/runs?event=pull_request&head_sha={head}&per_page=1")
    if not runs["workflow_runs"]:
        return None
    run = runs["workflow_runs"][0]
    if not (run["status"] == "completed" and run["conclusion"] == "success"
            and run["event"] == "pull_request" and run["path"] == ".github/workflows/ci.yml"
            and run["head_sha"] == head and run["head_repository"]["full_name"] == repository):
        return None

    attempt = f"actions/runs/{run['id']}/attempts/{run['run_attempt']}"
    jobs = api(f"{root}/{attempt}/jobs")["jobs"]
    merge = tested_merge(jobs, pr["number"])
    if not merge:
        return None
    commit = api(f"{root}/git/commits/{merge}")
    if (commit["sha"] == merge and commit["tree"]["sha"] == tree
            and len(commit["parents"]) == 2 and commit["parents"][1]["sha"] == head):
        return f"https://github.com/{repository}/{attempt}"
    return None


def main():
    sha = os.environ["GITHUB_SHA"]
    checkout, tree = subprocess.check_output(["git", "rev-parse", "HEAD", "HEAD^{tree}"], text=True).splitlines()
    if checkout != sha:
        sys.exit("Checkout does not match the requested deployment SHA")

    run = None
    try:
        run = verified_run(os.environ["GITHUB_REPOSITORY"], os.environ["GITHUB_REF_NAME"], sha, tree)
    except (KeyError, TypeError, ValueError, OSError, subprocess.SubprocessError) as error:
        print(f"::warning::CI metadata unavailable ({type(error).__name__}), using the full build")

    message = (f"Reusing [PR tests]({run}) for tree `{tree}`. Building bootJar."
               if run else "No matching verified PR tree. Running the full build and tests.")
    print(message)
    with open(os.environ["GITHUB_STEP_SUMMARY"], "a") as summary:
        print(message, file=summary)
    with open(os.environ["GITHUB_OUTPUT"], "a") as output:
        print(f"verified={'true' if run else 'false'}", file=output)


if __name__ == "__main__":
    main()
