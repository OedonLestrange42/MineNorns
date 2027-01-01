"""Run after Gradle build. Windows installation tests use disposable game folders."""
import hashlib
import io
import json
import os
from pathlib import Path
import subprocess
import tempfile
import unittest
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parents[1]
BUILD = ROOT / "build"
INDEX = json.loads((ROOT / "release/modrinth.index.json").read_bytes())
VERSION = INDEX["versionId"]
ZIP = BUILD / "distributions" / f"MineNorns-{VERSION}.zip"
JAR = BUILD / "libs" / f"minenorns-{VERSION}.jar"
API = INDEX["files"][0]


def fake_jar(path, mod_id, version):
    with ZipFile(path, "w") as jar:
        jar.writestr("fabric.mod.json", json.dumps({"id": mod_id, "version": version}))


class Packages(unittest.TestCase):
    def test_payloads(self):
        mod = JAR.read_bytes()
        with ZipFile(io.BytesIO(mod)) as jar:
            self.assertIsNone(jar.testzip())
            self.assertEqual(json.loads(jar.read("fabric.mod.json"))["version"], VERSION)
        with ZipFile(ZIP) as bundle, ZipFile(ZIP.with_suffix(".mrpack")) as pack:
            self.assertIsNone(bundle.testzip())
            self.assertIsNone(pack.testzip())
            self.assertEqual(json.loads(pack.read("modrinth.index.json")), INDEX)
            self.assertEqual(pack.read("overrides/mods/" + JAR.name), mod)
            self.assertEqual(bundle.read(JAR.name), mod)
            info = json.loads(bundle.read("install.json"))
            self.assertEqual(info["sha256"], hashlib.sha256(mod).hexdigest())
            self.assertEqual(info["fabricApi"], API)
            for name in ("Install.cmd", "Install.ps1", "Start-AI.cmd", "jev-server/quickstart.ps1",
                         "jev-server/work_log.py", "START-HERE.txt", "docs/zh_cn.md"):
                self.assertIn(name, bundle.namelist())
            for name in bundle.namelist() + pack.namelist():
                self.assertNotRegex(name.lower(), r"\.runtime|\.gguf|\.mca|\.log$|__pycache__")
            for name in bundle.namelist():
                if name.endswith("/") or name in ("install.json", JAR.name):
                    continue
                source = ROOT / name if (ROOT / name).exists() else ROOT / "release" / name
                self.assertEqual(bundle.read(name), source.read_bytes())
                if name not in ("Install.cmd", "Install.ps1"):
                    self.assertEqual(pack.read("overrides/MineNorns/" + name), bundle.read(name))


@unittest.skipUnless(os.name == "nt", "Windows installer")
class WindowsInstaller(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory(dir=BUILD, prefix="安装 测试 ")
        self.addCleanup(tmp.cleanup)
        self.base = Path(tmp.name)
        with ZipFile(ZIP) as bundle:
            bundle.extractall(self.base)
        self.game = self.base / "玩家 实例"
        self.mods = self.game / "mods"
        self.mods.mkdir(parents=True)
        self.api = self.mods / "api-renamed.jar"
        fake_jar(self.api, "fabric-api", API["path"].removeprefix("mods/fabric-api-").removesuffix(".jar"))

    def install(self, target, success=True):
        result = subprocess.run(
            ["cmd.exe", "/d", "/c", "Install.cmd", "-GameDir", str(target)],
            cwd=self.base, input=b"\n", capture_output=True, timeout=180)
        self.assertEqual(result.returncode == 0, success, result.stdout + result.stderr)

    def test_upgrade_and_repeat(self):
        old = self.mods / "old-renamed.jar"
        fake_jar(old, "minenorns", "2.1.0")
        previous = old.read_bytes()
        other = self.mods / "other.jar"
        fake_jar(other, "another-mod", "1.0.0")
        saves = self.game / "saves"
        saves.mkdir()
        (saves / "test").write_bytes(b"unchanged")
        original = {item: item.read_bytes() for item in (other, self.api, saves / "test")}
        self.install(self.mods)
        self.install(self.game)
        self.assertEqual((self.mods / JAR.name).read_bytes(), JAR.read_bytes())
        self.assertFalse(old.exists())
        self.assertEqual([p.read_bytes() for p in (self.game / "MineNorns-backups").rglob("*.jar")], [previous])
        for path, data in original.items():
            self.assertEqual(path.read_bytes(), data)

    def test_conflict_restores_old_mod(self):
        old = self.mods / "old.jar"
        fake_jar(old, "minenorns", "2.1.0")
        fake_jar(self.mods / JAR.name, "unrelated", "1.0.0")
        before = {p: p.read_bytes() for p in self.mods.iterdir()}
        self.install(self.game, success=False)
        self.assertEqual(before, {p: p.read_bytes() for p in self.mods.iterdir()})

    def test_refuse_incompatible_api(self):
        fake_jar(self.api, "fabric-api", "0.165.0+26.2")
        self.install(self.game, success=False)
        self.assertFalse((self.mods / JAR.name).exists())

    def test_damaged_download(self):
        (self.base / JAR.name).write_bytes(b"damaged")
        self.install(self.game, success=False)
        self.assertFalse((self.mods / JAR.name).exists())

    @unittest.skipUnless(os.getenv("MINENORNS_ONLINE_TEST"), "set MINENORNS_ONLINE_TEST=1 to fetch Fabric API")
    def test_fresh_download(self):
        self.api.unlink()
        self.install(self.game)
        api = (self.game / API["path"]).read_bytes()
        self.assertEqual(len(api), API["fileSize"])
        for algorithm, expected in API["hashes"].items():
            self.assertEqual(hashlib.new(algorithm, api).hexdigest(), expected)
        self.assertEqual((self.mods / JAR.name).read_bytes(), JAR.read_bytes())


if __name__ == "__main__":
    unittest.main()
