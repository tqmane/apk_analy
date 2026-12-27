import json
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[1]
SCRIPTS = ROOT / "scripts"


def run_script(name, *args, env=None):
    return subprocess.run(
        [sys.executable, str(SCRIPTS / name), *args],
        cwd=ROOT,
        capture_output=True,
        text=True,
        env=env,
    )


class ScaffoldAndValidationTest(unittest.TestCase):
    def scaffold(self, repo: Path, *extra):
        result = run_script(
            "scaffold_app.py",
            "--repo-root", str(repo),
            "--slug", "example-app",
            "--title", "Example App",
            "--package", "com.example.app",
            "--play-url", "https://play.google.com/store/apps/details?id=com.example.app&hl=en&gl=JP",
            "--target", "com.example.app",
            "--version", "1.2.3",
            "--version-code", "123",
            "--updated", "1794396352",
            "--prompt", "Example prompt",
            "--attempt", "1",
            "--max-attempts", "8",
            "--run-id", "999",
            *extra,
        )
        self.assertEqual(0, result.returncode, result.stderr + result.stdout)
        return result

    def test_scaffold_creates_api102_dexkit_module_and_resumable_state(self):
        with tempfile.TemporaryDirectory() as tmp:
            repo = Path(tmp)
            self.scaffold(repo)
            app_dir = repo / "apps" / "example-app"
            self.assertTrue((app_dir / "build.gradle.kts").is_file())
            self.assertTrue((app_dir / "src/main/resources/META-INF/xposed/module.prop").is_file())
            self.assertTrue((app_dir / "analysis/state.json").is_file())
            self.assertTrue((app_dir / "analysis/progress.json").is_file())
            build = (app_dir / "build.gradle.kts").read_text()
            self.assertIn("io.github.libxposed:api:102.0.0", build)
            self.assertIn("org.luckypray:dexkit:2.3.0", build)
            prop = (app_dir / "src/main/resources/META-INF/xposed/module.prop").read_text()
            self.assertIn("minApiVersion=102", prop)
            self.assertIn("targetApiVersion=102", prop)
            app_json = json.loads((app_dir / "app.json").read_text())
            self.assertEqual("com.example.app", app_json["package"])
            self.assertEqual("1.2.3", app_json["version"])

            # Validation requires DexKit usage in source (agent adds it).
            java_files = list((app_dir / "src/main/java").rglob("*.java"))
            java = java_files[0].read_text()
            java = java.replace(
                "import android.util.Log;",
                "import android.util.Log;\nimport org.luckypray.dexkit.DexKitBridge;",
            )
            java_files[0].write_text(java)
            validate = run_script("validate_app.py", str(app_dir))
            self.assertEqual(0, validate.returncode, validate.stderr + validate.stdout)

    def test_validation_fails_when_api102_or_dexkit_is_missing(self):
        with tempfile.TemporaryDirectory() as tmp:
            repo = Path(tmp)
            self.scaffold(repo)
            app_dir = repo / "apps" / "example-app"
            java_files = list((app_dir / "src/main/java").rglob("*.java"))
            validate = run_script("validate_app.py", str(app_dir))
            self.assertNotEqual(0, validate.returncode)
            self.assertIn("DexKit", validate.stderr)
            build = app_dir / "build.gradle.kts"
            build.write_text(build.read_text().replace("api:102.0.0", "api:101.0.0"))
            java = java_files[0]
            java.write_text(java.read_text().replace(
                "import android.util.Log;",
                "import android.util.Log;\nimport org.luckypray.dexkit.DexKitBridge;",
            ))
            validate = run_script("validate_app.py", str(app_dir))
            self.assertNotEqual(0, validate.returncode)
            self.assertIn("102", validate.stderr)

    def test_resume_preserves_progress_but_new_branch_resets_it(self):
        with tempfile.TemporaryDirectory() as tmp:
            repo = Path(tmp)
            self.scaffold(repo)
            app_dir = repo / "apps" / "example-app"
            progress = app_dir / "analysis/progress.json"
            progress.write_text(json.dumps({"phase": "hooks", "custom": True}), encoding="utf-8")
            done = app_dir / "analysis/DONE"
            done.write_text("done", encoding="utf-8")

            self.scaffold(repo, "--resume", "--attempt", "2")
            self.assertEqual({"phase": "hooks", "custom": True}, json.loads(progress.read_text()))
            self.assertTrue(done.exists())
            state = json.loads((app_dir / "analysis/state.json").read_text())
            self.assertEqual(2, state["attempt"])

            self.scaffold(repo, "--attempt", "1")
            self.assertNotIn("custom", progress.read_text())
            self.assertFalse(done.exists())


class WorkflowRuleTest(unittest.TestCase):
    def test_analyze_workflow_has_six_hour_cap_and_continuation(self):
        text = (ROOT / ".github/workflows/analyze.yml").read_text(encoding="utf-8")
        self.assertIn("timeout-minutes: 360", text)
        self.assertIn("timeout-minutes: 330", text)
        self.assertIn("scripts/checkpoint_loop.sh", text)
        self.assertIn("scripts/finalize_run.py", text)
        self.assertIn("workflows/analyze.yml/dispatches", (ROOT / "scripts/finalize_run.py").read_text(encoding="utf-8"))


if __name__ == "__main__":
    unittest.main()
