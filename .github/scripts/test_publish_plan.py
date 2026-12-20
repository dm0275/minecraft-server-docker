import json
import subprocess
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

import publish_plan as plan


FORGE = "pushForge1.18.2"
FABRIC = "pushFabric1.20.1"
BASE = "ubuntu:22.04"
OLD = "sha256:" + "a" * 64
NEW = "sha256:" + "b" * 64


def run(number, event="push", conclusion="success"):
    return dict(id=number, updated_at=str(number), head_sha=str(number) * 40,
                head_branch="master", status="completed", event=event,
                conclusion=conclusion, run_attempt=1)


def job(task, number, conclusion="success", digest=NEW):
    return dict(id=number, name=f"publish ({task})", completed_at=str(number),
                head_sha=str(number) * 40, conclusion=conclusion,
                steps=[{"name": f"Publish image on {BASE}@{digest}"}])


class PublishPlanTest(unittest.TestCase):
    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.plan = Path(directory.name)
        self.github = patch.object(plan, "github").start()
        self.addCleanup(patch.stopall)
        self.addCleanup(plan.resolve_digest.cache_clear)

    def test_partial_runs_and_targeted_manual_jobs_each_count(self):
        self.github.side_effect = [
            json.dumps({"workflow_runs": [run(4, "workflow_dispatch"), run(3, conclusion="cancelled"),
                                          run(2, "schedule", "failure"), run(1)]}),
            json.dumps([{"jobs": [job("pushVanilla1.21.1", 4)]}]),
            json.dumps([{"jobs": [job(FORGE, 3, "cancelled")]}, {"jobs": [job(FABRIC, 3)]}]),
            json.dumps([{"jobs": [job(FORGE, 2), job(FABRIC, 2, "failure")]}]),
        ]
        jobs = plan.last_publishes({FORGE, FABRIC, "pushVanilla1.21.1"})
        self.assertEqual({k: v["id"] for k, v in jobs.items()},
                         {FORGE: 2, FABRIC: 3, "pushVanilla1.21.1": 4})

    def test_rerun_uses_latest_completed_success(self):
        self.github.side_effect = [
            json.dumps({"workflow_runs": [dict(run(1), run_attempt=2, updated_at="5"), run(3)]}),
            json.dumps([{"jobs": [job(FABRIC, 1), job(FORGE, 1), job(FORGE, 4)]}]),
            json.dumps([{"jobs": [job(FORGE, 3), job(FABRIC, 3)]}]),
        ]
        jobs = plan.last_publishes({FORGE, FABRIC})
        self.assertEqual((jobs[FORGE]["id"], jobs[FABRIC]["id"]), (4, 3))

    def test_schedule_selects_only_stale_base_and_resolves_once(self):
        jobs = {FORGE: job(FORGE, 2, digest=OLD), FABRIC: job(FABRIC, 2)}
        with patch.object(plan, "last_publishes", return_value=jobs), \
                patch.object(plan, "snapshot", return_value=True) as snapshot, \
                patch.object(plan, "task_base", return_value=BASE), \
                patch.object(subprocess, "check_output", return_value=json.dumps({"digest": NEW})) as curl:
            plan.prepare(self.plan, set(jobs), True)
            snapshot.assert_called_once()
            curl.assert_called_once()
            self.github.assert_not_called()
            self.assertEqual(list(json.loads((self.plan / "refresh.json").read_text())), [FORGE])
            jobs[FORGE] = job(FORGE, 3)
            plan.prepare(self.plan, set(jobs), True)
            self.assertEqual(json.loads((self.plan / "refresh.json").read_text()), {})

    def test_push_ignores_base_and_keeps_only_usable_sources(self):
        jobs = {FORGE: job(FORGE, 1), FABRIC: job(FABRIC, 2)}
        with patch.object(plan, "last_publishes", return_value=jobs), \
                patch.object(plan, "snapshot", side_effect=[False, True]), \
                patch.object(plan, "resolve_digest") as resolve:
            plan.prepare(self.plan, set(jobs), False)
            resolve.assert_not_called()
            self.assertEqual(json.loads((self.plan / "baselines.json").read_text()), {FABRIC: "2" * 40})

    def test_legacy_log_and_unavailable_digest(self):
        legacy = dict(job(FORGE, 1), steps=[])
        self.github.return_value = f"#1 FROM docker.io/library/{BASE}@{OLD}\n".encode()
        self.assertEqual(plan.published_digest(legacy, BASE), OLD)
        self.github.return_value = b"no matching digest"
        self.assertIsNone(plan.published_digest(legacy, BASE))
        self.github.side_effect = subprocess.CalledProcessError(1, "gh", b"HTTP 503")
        with self.assertRaises(subprocess.CalledProcessError):
            plan.published_digest(legacy, BASE)

    def test_bad_upstream_response_stops_planning(self):
        with patch.object(subprocess, "check_output", return_value='{"digest":"oops"}'):
            with self.assertRaises(ValueError):
                plan.resolve_digest(BASE)


if __name__ == "__main__":
    unittest.main()
