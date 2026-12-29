import importlib.util
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

spec = importlib.util.spec_from_file_location(
    "cmb", Path(__file__).with_name("check-module-boundaries.py")
)
cmb = importlib.util.module_from_spec(spec)
spec.loader.exec_module(cmb)


def make_repo(root: Path, overrides=None, extra_src=None):
    mods = list(cmb.ALLOWED)
    (root / "settings.gradle.kts").write_text(
        "include(" + ", ".join(f'":{module}"' for module in mods) + ")\n",
        encoding="utf-8",
    )
    for module in mods:
        module_root = root.joinpath(*module.split(":"))
        (module_root / "src").mkdir(parents=True)
        plugin = (
            "alias(libs.plugins.kotlin.jvm)"
            if module in {"runtime-api", "runtime-manager", "package-manager"}
            else "alias(libs.plugins.android.library)"
        )
        deps = "".join(
            f'implementation(project(":{dependency}"))\n'
            for dependency in sorted(cmb.ALLOWED[module])
        )
        (module_root / "build.gradle.kts").write_text(
            f"plugins {{ {plugin} }}\ndependencies {{\n{deps}}}\n",
            encoding="utf-8",
        )
    for module, content in (overrides or {}).items():
        module_root = root.joinpath(*module.split(":"))
        (module_root / "build.gradle.kts").write_text(content, encoding="utf-8")
    for relative, content in (extra_src or {}).items():
        source = root / relative
        source.parent.mkdir(parents=True, exist_ok=True)
        source.write_text(content, encoding="utf-8")


class Boundaries(unittest.TestCase):
    def run_check(self, **kwargs):
        with tempfile.TemporaryDirectory() as directory:
            make_repo(Path(directory), **kwargs)
            return cmb.check(Path(directory))

    def test_clean(self):
        self.assertEqual(self.run_check(), [])

    def test_forbidden_dependency(self):
        problems = self.run_check(overrides={
            "runtime-api": (
                'plugins { alias(libs.plugins.kotlin.jvm) }\n'
                'dependencies { api(project(":app")) }\n'
            )
        })
        self.assertTrue(any("forbidden project dependency on :app" in item for item in problems))

    def test_android_import_in_pure_jvm_kotlin(self):
        problems = self.run_check(extra_src={
            "package-manager/src/main/A.kt": "import android.util.Log\n"
        })
        self.assertTrue(any("Android import" in item for item in problems))

    def test_android_import_in_pure_jvm_java(self):
        problems = self.run_check(extra_src={
            "runtime-api/src/main/A.java": "import androidx.annotation.Nullable;\n"
        })
        self.assertTrue(any("Android import" in item for item in problems))

    def test_android_import_allowed_in_android_module(self):
        self.assertEqual(self.run_check(extra_src={
            "terminal-core/src/main/A.kt": "import android.util.Log\n"
        }), [])

    def test_unknown_module(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            make_repo(root)
            settings = root / "settings.gradle.kts"
            settings.write_text(
                settings.read_text(encoding="utf-8") + 'include(":new-thing")\n',
                encoding="utf-8",
            )
            self.assertTrue(any("new-thing" in item for item in cmb.check(root)))

    def test_dependency_cycle(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            with patch.dict(cmb.ALLOWED, {"runtime-api": {"runtime-manager"}}):
                make_repo(root, overrides={
                    "runtime-api": (
                        'plugins { alias(libs.plugins.kotlin.jvm) }\n'
                        'dependencies { implementation(project(":runtime-manager")) }\n'
                    )
                })
                problems = cmb.check(root)
            self.assertTrue(any("cycle detected" in item for item in problems))


if __name__ == "__main__":
    unittest.main()
