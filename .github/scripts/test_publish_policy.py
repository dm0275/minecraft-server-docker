import os
import subprocess
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

import publish_policy as policy

BASE = "a" * 40
HEAD = "b" * 40
ENV = {
    "GITHUB_EVENT_NAME": "push",
    "GITHUB_REF": "refs/heads/master",
    "GITHUB_REPOSITORY": policy.REPO,
    "GITHUB_ACTOR_ID": "13422331",
    "GITHUB_TRIGGERING_ACTOR": "dm0275",
    "GITHUB_SHA": HEAD,
}


class PublishPolicyTest(unittest.TestCase):
    def setUp(self):
        self.api = patch.object(policy, "api").start()
        self.git = patch.object(policy, "git").start()
        self.addCleanup(patch.stopall)
        self.pr = {
            "number": 14, "merged_at": "2026-12-14", "merged": True,
            "merge_commit_sha": HEAD, "base": {"ref": "master", "repo": {"full_name": policy.REPO}},
            "user": {"login": "dependabot[bot]"}, "merged_by": {"id": policy.OWNER_ID},
        }
        self.api.side_effect = [
            {"workflow_runs": [{"id": 2, "head_sha": HEAD}, {"id": 1, "head_sha": BASE}]},
            {"jobs": [{"name": "publish", "conclusion": "skipped"}]},
            {"jobs": [{"name": "publish (pushForge1.14.4)", "conclusion": "success"}]},
            [self.pr], self.pr,
        ]
        self.git.side_effect = [b"", b"config/forge-versions.yaml\0", HEAD.encode()]

    def test_owner_merge_of_bot_pr_skips_empty_baseline(self):
        self.assertEqual(policy.decide(ENV)[0], "automatic")
        self.git.assert_called_with("rev-list", "--first-parent", "--max-count=11", f"{BASE}..{HEAD}")

    def test_manual_owner_run(self):
        self.assertEqual(policy.decide(dict(ENV, GITHUB_EVENT_NAME="workflow_dispatch"))[0], "automatic")

    def test_untrusted_triggers(self):
        for overrides in [
            {"GITHUB_EVENT_NAME": "schedule"}, {"GITHUB_EVENT_NAME": "pull_request"},
            {"GITHUB_ACTOR_ID": "42"}, {"GITHUB_TRIGGERING_ACTOR": "other"},
            {"GITHUB_REF": "refs/heads/other"}, {"GITHUB_REPOSITORY": "other/fork"},
            {"GITHUB_EVENT_NAME": "workflow_dispatch", "GITHUB_ACTOR_ID": "42"},
        ]:
            with self.subTest(overrides=overrides):
                self.assertEqual(policy.decide({**ENV, **overrides})[0], "review")
        self.api.assert_not_called()

    def test_other_merger_even_when_owner_authored(self):
        self.pr.update(user={"id": policy.OWNER_ID}, merged_by={"id": 42})
        self.assertEqual(policy.decide(ENV)[0], "review")

    def test_wrong_merge_revision(self):
        self.pr["merge_commit_sha"] = BASE
        self.assertEqual(policy.decide(ENV)[0], "review")

    def test_earlier_untrusted_change(self):
        self.git.side_effect = [b"", b"config/forge-versions.yaml\0", f"{HEAD}\n{'c' * 40}".encode()]
        with patch.object(policy, "owner_merged", side_effect=[True, False]):
            self.assertEqual(policy.decide(ENV)[0], "review")

    def test_sensitive_files_on_push_and_dispatch(self):
        with patch.object(policy, "last_release", return_value=BASE):
            for event in ("push", "workflow_dispatch"):
                for path in (".github/workflows/publish.yaml", "build.gradle.kts",
                             "forge/Dockerfile", "files/start-minecraft.sh", "unknown"):
                    with self.subTest(event=event, path=path):
                        self.git.side_effect = [b"", b"README.md\0" + path.encode() + b"\0"]
                        self.assertEqual(policy.decide(dict(ENV, GITHUB_EVENT_NAME=event))[0], "review")

    def test_missing_baseline(self):
        self.api.side_effect = [{"workflow_runs": []}]
        self.assertEqual(policy.decide(ENV)[0], "review")

    def test_api_failure_requests_review(self):
        self.api.side_effect = subprocess.CalledProcessError(1, "gh")
        with tempfile.TemporaryDirectory() as directory:
            output = Path(directory) / "output"
            summary = Path(directory) / "summary"
            with patch.dict(os.environ, **ENV, GITHUB_OUTPUT=str(output), GITHUB_STEP_SUMMARY=str(summary)):
                policy.main()
            self.assertEqual(output.read_text(), "decision=review\n")


if __name__ == "__main__":
    unittest.main()
