"""Route production releases using GitHub identities, without Docker credentials."""

import json
import os
import re
import subprocess

OWNER_ID = 13422331  # @dm0275
REPO = "dm0275/minecraft-server-docker"
# New files, including new ways of running build code, require review by default.
ROUTINE_FILES = {
    b"config/vanilla-versions.yaml",
    b"config/forge-versions.yaml",
    b"config/fabric-versions.yaml",
    b"README.md",
    b".gitignore",
    b"docker-compose.yml",
}


def api(endpoint):
    return json.loads(subprocess.check_output(
        ["gh", "api", f"repos/{REPO}/{endpoint}"], timeout=15
    ))


def last_release():
    # Empty image plans can succeed without ever reaching the production job.
    runs = api("actions/workflows/publish.yaml/runs?branch=master&status=success&per_page=10")
    for run in runs["workflow_runs"]:
        jobs = api(f"actions/runs/{run['id']}/jobs?per_page=100")
        if any(job["name"].startswith("publish (") and job["conclusion"] == "success"
               for job in jobs["jobs"]):
            return run["head_sha"]
    return None


def owner_merged(sha):
    # The commit endpoint lists associated PRs but omits merged_by.
    matches = [pr for pr in api(f"commits/{sha}/pulls")
               if pr["merge_commit_sha"] == sha and pr["merged_at"]
               and pr["base"]["ref"] == "master"]
    if len(matches) != 1:
        return False
    pr = api(f"pulls/{matches[0]['number']}")
    return (pr["merged"] and pr["merge_commit_sha"] == sha
            and pr["base"]["ref"] == "master" and pr["base"]["repo"]["full_name"] == REPO
            and pr["merged_by"]["id"] == OWNER_ID)


def git(*args):
    return subprocess.check_output(["git", *args])


def decide(env):
    event = env["GITHUB_EVENT_NAME"]
    if event not in ("push", "workflow_dispatch"):
        return "review", "Scheduled or unrecognized trigger"
    if (env["GITHUB_REPOSITORY"] != REPO or env["GITHUB_REF"] != "refs/heads/master"
            or env["GITHUB_ACTOR_ID"] != str(OWNER_ID)
            or env["GITHUB_TRIGGERING_ACTOR"] != "dm0275"):
        return "review", "Run was initiated or retried by another account"

    head = env["GITHUB_SHA"]
    base = last_release()
    if not base or not re.fullmatch("[a-f0-9]{40}", base):
        return "review", "No recent successful image publish found"
    git("merge-base", "--is-ancestor", base, head)
    paths = git("diff", "--no-renames", "--name-only", "-z", base, head)
    if set(paths.split(b"\0")) - ROUTINE_FILES - {b""}:
        return "review", "Changes outside routine version and documentation files"

    if event == "workflow_dispatch":
        return "automatic", "Owner requested a manual publish"

    # A push can include changes left over from failed or cancelled runs.
    # Follow master only, excluding the commits inside merged PR branches.
    commits = git("rev-list", "--first-parent", "--max-count=11", f"{base}..{head}")
    revisions = commits.decode().splitlines()
    if not revisions or len(revisions) > 10 or not all(map(owner_merged, revisions)):
        return "review", "Could not verify every pending merge as owner-authorized"
    return "automatic", "Owner merged all pending changes"


def main():
    try:
        decision, reason = decide(os.environ)
    except (KeyError, ValueError, TypeError, OSError, subprocess.SubprocessError):
        decision, reason = "review", "GitHub identity or release history could not be verified"
    with open(os.environ["GITHUB_STEP_SUMMARY"], "a") as summary:
        print(f"## Publish decision — {decision}\n\n{reason}.", file=summary)
    with open(os.environ["GITHUB_OUTPUT"], "a") as output:
        print(f"decision={decision}", file=output)


if __name__ == "__main__":
    main()
