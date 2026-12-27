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
    def scaffold(self, repo: Path, slug="example-app", package="com.example.app", title="Example App", *extra):
        result = run_script(
            "scaffold_app.py",
            "--repo-root", str(repo),
            "--slug", slug,
            "--title", title,
            "--package", package,
            "--play-url", f"https://play.google.com/store/apps/details?id={package}&hl=en&gl=JP",
            "--target", package,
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

    def test_scaffold_registers_multiple_apps_in_single_unified_module(self):
        with tempfile.TemporaryDirectory() as tmp:
            repo = Path(tmp)
            self.scaffold(repo, "example-app", "com.example.app", "Example App")
            self.scaffold(repo, "second-app", "com.second.app", "Second App")

            module_dir = repo / "app"
            app1_dir = repo / "apps" / "example-app"
            app2_dir = repo / "apps" / "second-app"

            # Only the single unified :app Gradle module exists; no per-app build.gradle.kts.
            self.assertTrue((module_dir / "build.gradle.kts").is_file())
            self.assertFalse((app1_dir / "build.gradle.kts").exists())
            self.assertFalse((app2_dir / "build.gradle.kts").exists())

            self.assertTrue((module_dir / "src/main/resources/META-INF/xposed/module.prop").is_file())
            self.assertTrue((app1_dir / "analysis/state.json").is_file())
            self.assertTrue((app1_dir / "analysis/progress.json").is_file())

            build = (module_dir / "build.gradle.kts").read_text(encoding="utf-8")
            self.assertIn("io.github.libxposed:api:102.0.0", build)
            self.assertIn("org.luckypray:dexkit:2.3.0", build)
            self.assertIn("arm64-v8a", build)

            prop = (module_dir / "src/main/resources/META-INF/xposed/module.prop").read_text(encoding="utf-8")
            self.assertIn("minApiVersion=102", prop)
            self.assertIn("targetApiVersion=102", prop)

            scopes = (module_dir / "src/main/resources/META-INF/xposed/scope.list").read_text(encoding="utf-8").splitlines()
            self.assertEqual(["com.example.app", "com.second.app"], scopes)

            registry = (module_dir / "src/main/java/dev/tqmane/apkanaly/AppHookRegistry.java").read_text(encoding="utf-8")
            self.assertIn("dev.tqmane.apkanaly.apps.example_app.ExampleAppHandler", registry)
            self.assertIn("dev.tqmane.apkanaly.apps.second_app.SecondAppHandler", registry)

            app_json = json.loads((app1_dir / "app.json").read_text(encoding="utf-8"))
            self.assertEqual("com.example.app", app_json["package"])
            self.assertEqual("1.2.3", app_json["version"])
            self.assertEqual("dev.tqmane.apkanaly.ApkAnalyModule", app_json["module_class"])
            self.assertEqual("dev.tqmane.apkanaly.apps.example_app.ExampleAppHandler", app_json["handler_class"])

            # Per-app validation requires DexKit usage inside that app's handler package.
            handler_java = repo / app_json["source_dir"] / "ExampleAppHandler.java"
            text = handler_java.read_text(encoding="utf-8").replace(
                "import android.util.Log;",
                "import android.util.Log;\nimport org.luckypray.dexkit.DexKitBridge;",
            )
            handler_java.write_text(text, encoding="utf-8")
            validate = run_script("validate_app.py", str(app1_dir))
            self.assertEqual(0, validate.returncode, validate.stderr + validate.stdout)

    def test_validation_fails_when_api102_dexkit_or_single_module_rule_is_violated(self):
        with tempfile.TemporaryDirectory() as tmp:
            repo = Path(tmp)
            self.scaffold(repo)
            app_dir = repo / "apps" / "example-app"
            module_dir = repo / "app"

            # Unimplemented app handler without DexKit import fails focused validation.
            validate = run_script("validate_app.py", str(app_dir))
            self.assertNotEqual(0, validate.returncode)
            self.assertIn("DexKit", validate.stderr)

            handler_java = module_dir / "src/main/java/dev/tqmane/apkanaly/apps/example_app/ExampleAppHandler.java"
            handler_java.write_text(
                handler_java.read_text(encoding="utf-8").replace(
                    "import android.util.Log;",
                    "import android.util.Log;\nimport org.luckypray.dexkit.DexKitBridge;",
                ),
                encoding="utf-8",
            )

            # Stray per-app build.gradle.kts must be rejected.
            stray = app_dir / "build.gradle.kts"
            stray.write_text("// stray module\n", encoding="utf-8")
            validate = run_script("validate_app.py", str(app_dir))
            self.assertNotEqual(0, validate.returncode)
            self.assertIn("per-app Gradle module is forbidden", validate.stderr)
            stray.unlink()

            # Downgrading libxposed API from 102 must be rejected.
            build = module_dir / "build.gradle.kts"
            build.write_text(build.read_text(encoding="utf-8").replace("api:102.0.0", "api:101.0.0"), encoding="utf-8")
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

            self.scaffold(repo, "example-app", "com.example.app", "Example App", "--resume", "--attempt", "2")
            self.assertEqual({"phase": "hooks", "custom": True}, json.loads(progress.read_text(encoding="utf-8")))
            self.assertTrue(done.exists())
            state = json.loads((app_dir / "analysis/state.json").read_text(encoding="utf-8"))
            self.assertEqual(2, state["attempt"])

            self.scaffold(repo, "example-app", "com.example.app", "Example App", "--attempt", "1")
            self.assertNotIn("custom", progress.read_text(encoding="utf-8"))
            self.assertFalse(done.exists())

    def test_current_repository_passes_unified_module_validation(self):
        validate = run_script("validate_app.py")
        self.assertEqual(0, validate.returncode, validate.stderr + validate.stdout)


class WorkflowRuleTest(unittest.TestCase):
    def test_analyze_workflow_has_six_hour_cap_continuation_and_emulator(self):
        text = (ROOT / ".github/workflows/analyze.yml").read_text(encoding="utf-8")
        self.assertIn("timeout-minutes: 360", text)
        self.assertIn("timeout-minutes: 330", text)
        self.assertIn("scripts/checkpoint_loop.sh", text)
        self.assertIn("scripts/finalize_run.py", text)
        self.assertIn("reactivecircus/android-emulator-runner@v2", text)
        self.assertIn("scripts/emulator_test.sh", text)
        self.assertIn("workflows/analyze.yml/dispatches", (ROOT / "scripts/finalize_run.py").read_text(encoding="utf-8"))

    def test_build_workflow_runs_unified_build_and_arm64_emulator_test(self):
        text = (ROOT / ".github/workflows/build.yml").read_text(encoding="utf-8")
        self.assertIn(":app:assembleDebug", text)
        self.assertIn("-Parm64Only=true", text)
        self.assertIn("reactivecircus/android-emulator-runner@v2", text)
        self.assertIn("target: google_apis", text)
        self.assertIn("scripts/emulator_test.sh", text)


if __name__ == "__main__":
    unittest.main()
