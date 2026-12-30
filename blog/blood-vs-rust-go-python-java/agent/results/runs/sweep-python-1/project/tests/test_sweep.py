"""Tests for the retention logic, using an in-memory file system and a fixed clock."""

import posixpath
import unittest
from datetime import datetime, timezone

from app.__main__ import parse_args
from app.core import ConfigError, NotFoundError, parse_rules, sweep

NOW = datetime(2026, 12, 30, 23, 59, 59, tzinfo=timezone.utc).timestamp()


class MemoryFileSystem:
    def __init__(self, conf: str, *names: str) -> None:
        self.files = {"d/retention.conf": conf.encode()}
        self.files.update({f"d/{name}": name.encode() for name in names})
        self.dirs = {"d"}

    def read_bytes(self, path: str) -> bytes:
        if path not in self.files:
            raise FileNotFoundError(path)
        return self.files[path]

    def list_files(self, path: str) -> list[str]:
        return [posixpath.basename(p) for p in self.files if posixpath.dirname(p) == path]

    def exists(self, path: str) -> bool:
        return path in self.files or path in self.dirs

    def is_dir(self, path: str) -> bool:
        return path in self.dirs

    def make_dir(self, path: str) -> None:
        if path in self.files:
            raise FileExistsError(path)
        self.dirs.add(path)

    def move(self, source: str, target: str) -> None:
        assert not self.exists(target), f"would overwrite {target}"
        self.files[target] = self.files.pop(source)

    def remove(self, path: str) -> None:
        del self.files[path]

    def append(self, path: str, data: bytes) -> None:
        self.files[path] = self.files.get(path, b"") + data


def run(fs: MemoryFileSystem, dry_run: bool = False) -> list[str]:
    lines: list[str] = []
    sweep("d", fs, lambda: NOW, lines.append, dry_run)
    return lines


class SweepTest(unittest.TestCase):
    def test_age_boundary(self) -> None:
        fs = MemoryFileSystem(
            ".log 7 delete\n",
            "a-2026-12-23.log",  # exactly 7 days
            "b-2026-12-22.log",  # 8 days
            "c-2027-01-01.log",  # future
        )
        self.assertEqual(
            run(fs),
            ["delete b-2026-12-22.log", "archived=0 deleted=1 kept=2 ignored=0"],
        )
        self.assertIn("d/a-2026-12-23.log", fs.files)
        self.assertNotIn("d/b-2026-12-22.log", fs.files)

    def test_archive_name_collision(self) -> None:
        name = "a-2026-01-01.log"
        fs = MemoryFileSystem(".log 0 archive", name)
        fs.dirs.update({"d/archive", f"d/archive/{name}.1"})
        fs.files[f"d/archive/{name}"] = b"old"
        run(fs)
        self.assertEqual(fs.files[f"d/archive/{name}"], b"old")
        self.assertEqual(fs.files[f"d/archive/{name}.2"], name.encode())
        self.assertNotIn(f"d/{name}", fs.files)

    def test_dry_run_changes_nothing_and_prints_the_same(self) -> None:
        conf = ".log 1 archive\n.tmp 1 delete\n"
        names = ("a-2026-01-01.log", "b-2026-01-01.tmp", "notes.txt")
        fs = MemoryFileSystem(conf, *names)
        before = (dict(fs.files), set(fs.dirs))
        dry = run(fs, dry_run=True)
        self.assertEqual((fs.files, fs.dirs), before)
        self.assertEqual(dry, run(MemoryFileSystem(conf, *names)))

    def test_log_and_byte_order(self) -> None:
        fs = MemoryFileSystem(".x 0 delete", "b-2026-01-01.x", "B-2026-01-01.x")
        fs.files["d/sweep.log"] = b"earlier\n"
        lines = run(fs)
        self.assertEqual(lines[:2], ["delete B-2026-01-01.x", "delete b-2026-01-01.x"])
        stamp = int(NOW)
        self.assertEqual(
            fs.files["d/sweep.log"],
            f"earlier\n{stamp} delete B-2026-01-01.x\n{stamp} delete b-2026-01-01.x\n".encode(),
        )

    def test_unmatched_files_are_ignored(self) -> None:
        fs = MemoryFileSystem(
            ".log 0 delete\n.gz 0 delete\n",
            "a-2026-02-30.log",  # not a real date
            "-2026-01-01.log",  # empty stem
            "a-2026-01-01.log.bak",
            "a-2026-01-01.tar.gz",  # suffix is .tar.gz, not .gz
            "plain.log",
        )
        self.assertEqual(run(fs), ["archived=0 deleted=0 kept=0 ignored=5"])

    def test_first_matching_rule_applies(self) -> None:
        fs = MemoryFileSystem(".log 999 delete\n.log 0 delete\n", "a-2026-01-01.log")
        self.assertEqual(run(fs), ["archived=0 deleted=0 kept=1 ignored=0"])

    def test_invalid_rule_reports_its_line_and_changes_nothing(self) -> None:
        fs = MemoryFileSystem("# c\n.log 0 delete\n.tmp -1 delete\nbad\n", "a-2026-01-01.log")
        before = dict(fs.files)
        with self.assertRaisesRegex(ConfigError, r"^retention\.conf:3: "):
            run(fs)
        self.assertEqual(fs.files, before)

    def test_rule_validation(self) -> None:
        for line in (
            ". 1 delete", "log 1 delete", ".a 36501 delete", ".a +1 delete",
            ".a 1.5 delete", ".a \u0661 delete", ".a " + "9" * 5000 + " delete",
            ".a 1 remove", ".a 1", ".a 1 delete x", ".a\t1\tdelete", "  # indented",
        ):
            with self.subTest(line=line[:30]), self.assertRaises(ConfigError):
                parse_rules(line)
        rules = parse_rules("\n   \n# x\n.tar.gz   036500  archive\n")
        self.assertEqual([(r.suffix, r.days) for r in rules], [(".tar.gz", 36500)])

    def test_missing_directory_or_config(self) -> None:
        for directory in ("nowhere", ""):
            with self.subTest(directory=directory), self.assertRaises(NotFoundError):
                sweep(directory, MemoryFileSystem(""), lambda: NOW, print)

    def test_archive_blocked_by_a_file(self) -> None:
        for dry_run in (False, True):
            fs = MemoryFileSystem(".log 0 archive", "a-2026-01-01.log", "archive")
            with self.subTest(dry_run=dry_run), self.assertRaises(OSError):
                run(fs, dry_run)


class ArgumentTest(unittest.TestCase):
    def test_usage(self) -> None:
        self.assertEqual(parse_args(["x"]), ("x", False))
        self.assertEqual(parse_args(["--dry-run", "x"]), ("x", True))
        for args in ([], ["--dry-run"], ["x", "--dry-run"], ["x", "y"], ["--force"]):
            with self.subTest(args=args):
                self.assertIsNone(parse_args(args))


if __name__ == "__main__":
    unittest.main()
