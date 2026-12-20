"""Prepare per-image Gradle comparisons and pin the bases of selected builds."""

import json
import os
import re
import subprocess
import sys
from functools import lru_cache
from pathlib import Path

FAMILIES = ("vanilla", "forge", "fabric")
DIGEST = r"sha256:[0-9a-f]{64}"


def github(path, *options):
    return subprocess.check_output(
        ["gh", "api", f"repos/{os.environ['GITHUB_REPOSITORY']}/actions/{path}", *options],
        timeout=60,
    )


def last_publishes(tasks):
    # A rerun of an older commit can be the most recent writer of a tag.
    runs = json.loads(github("workflows/publish.yaml/runs?branch=master&per_page=100"))
    latest = {}
    for run in sorted(runs["workflow_runs"], key=lambda r: r["updated_at"], reverse=True):
        if latest and tasks <= latest.keys() and run["updated_at"] < min(j["completed_at"] for j in latest.values()):
            break
        if run["event"] not in ("push", "schedule", "workflow_dispatch"):
            continue
        if run["head_branch"] != "master" or not re.fullmatch("[0-9a-f]{40}", run["head_sha"]):
            continue
        if run["status"] != "completed" and run["run_attempt"] == 1:
            continue
        pages = json.loads(github(f"runs/{run['id']}/jobs?filter=all&per_page=100", "--paginate", "--slurp"))
        for page in pages:
            for job in page["jobs"]:
                match = re.fullmatch(r"publish \(([^)]+)\)", job["name"])
                if not match or job["conclusion"] != "success":
                    continue
                task = match[1]
                if task in tasks and (task not in latest or job["completed_at"] > latest[task]["completed_at"]):
                    latest[task] = job
    return latest


@lru_cache(None)
def base_image(family):
    dockerfile = Path(family, "Dockerfile").read_text()
    sources = re.findall(r"^\s*FROM\s+(\S+)", dockerfile, re.I | re.M)
    if len(sources) != 1 or not re.fullmatch(r"(?:[a-z0-9_-]+/)?[a-z0-9_-]+:[\w.-]+", sources[0]):
        raise ValueError(f"Expected one tagged Docker Hub base in {family}/Dockerfile")
    return sources[0]


@lru_cache(None)
def resolve_digest(base):
    repo, tag = base.split(":")
    namespace, _, name = repo.rpartition("/")
    url = f"https://hub.docker.com/v2/namespaces/{namespace or 'library'}/repositories/{name}/tags/{tag}"
    data = subprocess.check_output(["curl", "-fsSL", "--retry", "3", "--max-time", "30", url])
    digest = json.loads(data)["digest"]
    if not re.fullmatch(DIGEST, digest):
        raise ValueError(f"Invalid manifest digest for {base}")
    print(f"Resolved {base}@{digest}")
    return digest


def published_digest(job, base):
    for step in job["steps"]:
        match = re.fullmatch(rf"Publish image on .+@({DIGEST})", step["name"])
        if match:
            return match[1]
    # Before digest pinning, only the job's BuildKit log recorded the resolved FROM.
    try:
        log = github(f"jobs/{job['id']}/logs", "--allow-escape-sequences").decode(errors="replace")
    except subprocess.CalledProcessError as error:
        # Expired logs mean an unknown base. Transient API errors must not
        # accidentally turn a scheduled check into a full refresh.
        if b"404" not in error.output and b"410" not in error.output:
            raise
        print(f"::warning::Expired log for job {job['id']}")
        return None
    matches = set(re.findall(rf" FROM (?:docker.io/)?(?:library/)?{re.escape(base)}@({DIGEST})\b", log))
    return matches.pop() if len(matches) == 1 else None


def snapshot(directory, sha):
    if not re.fullmatch("[0-9a-f]{40}", sha):
        raise ValueError("Invalid source revision")
    if subprocess.run(["git", "merge-base", "--is-ancestor", sha, "HEAD"]).returncode:
        return False
    (directory / "config").mkdir(parents=True)
    paths = subprocess.check_output(["git", "diff", "--name-only", "--no-renames", "-z", sha, "HEAD"])
    (directory / "paths").write_bytes(paths)
    for family in FAMILIES:
        path = f"config/{family}-versions.yaml"
        config = subprocess.run(["git", "show", f"{sha}:{path}"], stdout=subprocess.PIPE)
        if config.returncode:
            return False
        (directory / path).write_bytes(config.stdout)
    return True


def prepare(plan, tasks, scheduled):
    jobs = last_publishes(tasks)
    snapshots = {}
    baselines = {}
    for task, job in jobs.items():
        sha = job["head_sha"]
        if sha not in snapshots:
            snapshots[sha] = snapshot(plan / sha, sha)
        if snapshots[sha]:
            baselines[task] = sha
    (plan / "baselines.json").write_text(json.dumps(baselines))
    if scheduled:
        refresh = {}
        for task in baselines:
            job = jobs[task]
            base = task_base(task)
            digest = resolve_digest(base)
            previous = published_digest(job, base)
            if previous != digest:
                reason = "Base digest changed" if previous else "No recorded base digest"
                refresh[task] = f"{reason} ({base})"
        (plan / "refresh.json").write_text(json.dumps(refresh))


def task_base(task):
    family = next(f for f in FAMILIES if task.startswith("push" + f.capitalize()))
    return base_image(family)


def gradle(task, plan=None):
    env = os.environ.copy()
    env.pop("GH_TOKEN", None)
    if plan is not None:
        env["IMAGE_PLAN_DIR"] = str(plan)
    subprocess.run(["bash", ".github/scripts/gradle-with-retry.sh", task], env=env, check=True)
    return json.loads(Path("output.json").read_text())


def main():
    plan = Path(sys.argv[1])
    event = os.environ["GITHUB_EVENT_NAME"]
    if event == "pull_request":
        # HEAD is GitHub's test merge, so compare it directly with the PR base.
        selection = "changed" if snapshot(plan, os.environ["PR_BASE_SHA"]) else "all"
        if selection == "all":
            print("::warning::No usable PR base. Selecting all images.")
    elif event in ("push", "schedule"):
        # Ask Gradle for the exact inventory before looking up successful jobs.
        inventory = gradle("setupPush")
        tasks = {row["task"] for row in inventory["include"]}
        prepare(plan, tasks, event == "schedule")
        selection = "per-image"
    elif event == "workflow_dispatch":
        selection = (os.environ.get("IMAGES") or "all").strip()
        if selection in ("changed", "per-image"):
            raise ValueError("Choose all or specify image IDs.")
    else:
        raise ValueError(f"Unexpected event {event}")

    (plan / "selection").write_text(selection)
    if event == "pull_request":
        gradle("setupBuild", plan)
        return
    matrix = gradle("setupPush", plan)
    for row in matrix["include"]:
        base = task_base(row["task"])
        row.update(base=base, digest=resolve_digest(base))
    Path("output.json").write_text(json.dumps(matrix))


if __name__ == "__main__":
    main()
