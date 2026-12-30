"""Tests for the retention logic: in-memory file system, fixed clock."""

import posixpath
import unittest
from datetime import datetime, timezone

from app.sweep import ConfigError, MissingInput, parse_rules, sweep

NOW = datetime(2026, 3, 31, 23, 59, 59, tzinfo=timezone.utc).timestamp()


class MemoryFileSystem:
    def __init__(self, files: dict[str, bytes], conf: bytes | None = b".log 30 delete\n") -> None:
        self.files = {f"d/{name}": data for name, data in files.items()}
        if conf is not None:
            self.files["d/retention.conf"] = conf
        self.dirs = {"d"}

    def is_dir(self, path):
        return path in self.dirs

    def read_bytes(self, path):
        if path not in self.files:
            raise FileNotFoundError(path)
        return self.files[path]

    def list_files(self, path):
        return [posixpath.basename(p) for p in self.files if posixpath.dirname(p) == path]

    def exists(self, path):
        return path in self.files or path in self.dirs

    def make_dir(self, path):
        self.dirs.add(path)

    def move(self, source, target):
        if self.exists(target):
            raise FileExistsError(target)
        self.files[target] = self.files.pop(source)

    def remove(self, path):
        del self.files[path]

    def append(self, path, data):
        self.files[path] = self.files.get(path, b"") + data


def run(fs, dry_run=False):
    lines = []
    sweep("d", fs, lambda: NOW, lines.append, dry_run)
    return lines


class SweepTest(unittest.TestCase):
    def test_exact_age_boundary(self):
        # 2026-03-01 is 30 days before 2026-03-31; 02-28 is 31.
        fs = MemoryFileSystem({"a-2026-03-01.log": b"", "a-2026-02-28.log": b""})
        self.assertEqual(
            run(fs),
            ["delete a-2026-02-28.log", "archived=0 deleted=1 kept=1 ignored=0"],
        )
        self.assertIn("d/a-2026-03-01.log", fs.files)
        self.assertNotIn("d/a-2026-02-28.log", fs.files)

    def test_archive_name_collision_never_overwrites(self):
        name = "a-2025-01-01.log"
        fs = MemoryFileSystem({name: b"new"}, b".log 0 archive")
        fs.dirs.add("d/archive")
        fs.files[f"d/archive/{name}"] = b"old"
        fs.files[f"d/archive/{name}.1"] = b"older"
        run(fs)
        self.assertEqual(fs.files[f"d/archive/{name}"], b"old")
        self.assertEqual(fs.files[f"d/archive/{name}.1"], b"older")
        self.assertEqual(fs.files[f"d/archive/{name}.2"], b"new")

    def test_dry_run_changes_nothing_and_prints_the_same(self):
        files = {"a-2025-01-01.log": b"", "b-2025-01-01.gz": b""}
        conf = b".log 1 delete\n.gz 1 archive\n"
        dry, real = MemoryFileSystem(files, conf), MemoryFileSystem(files, conf)
        before = (dict(dry.files), set(dry.dirs))
        self.assertEqual(run(dry, dry_run=True), run(real))
        self.assertEqual((dry.files, dry.dirs), before)

    def test_log_order_and_counts(self):
        fs = MemoryFileSystem(
            {
                "b-2025-01-01.log": b"",
                "B-2025-01-01.log": b"",
                "c-2027-01-01.log": b"",
                "d-2026-02-30.log": b"",
                "-2025-01-01.log": b"",
                "e-2025-01-01.txt": b"",
                "sweep.log": b"earlier\n",
            }
        )
        self.assertEqual(
            run(fs),
            [
                "delete B-2025-01-01.log",
                "delete b-2025-01-01.log",
                "archived=0 deleted=2 kept=1 ignored=3",
            ],
        )
        stamp = int(NOW)
        self.assertEqual(
            fs.files["d/sweep.log"],
            f"earlier\n{stamp} delete B-2025-01-01.log\n"
            f"{stamp} delete b-2025-01-01.log\n".encode(),
        )

    def test_suffix_is_exact_and_first_rule_wins(self):
        fs = MemoryFileSystem(
            {"a-2025-01-01.tar.gz": b"", "b-2025-01-01.gz": b""},
            b".gz 36500 delete\n.tar.gz 0 archive\n.tar.gz 0 delete\n",
        )
        self.assertEqual(
            run(fs, dry_run=True),
            ["archive a-2025-01-01.tar.gz", "archived=1 deleted=0 kept=1 ignored=0"],
        )

    def test_invalid_rule_reports_first_bad_line_and_changes_nothing(self):
        fs = MemoryFileSystem({"a-2025-01-01.log": b""}, b"# c\n\n.log 1 delete\n.x -1 delete\nbad")
        before = dict(fs.files)
        with self.assertRaisesRegex(ConfigError, r"^retention\.conf:4: "):
            run(fs)
        self.assertEqual(fs.files, before)

    def test_rule_validation(self):
        for line in (". 1 delete", "log 1 delete", ".l 36501 delete", ".l +1 delete",
                     ".l " + "9" * 5000 + " delete", ".l 1 remove", ".l\t1\tdelete", ".l 1"):
            with self.subTest(line=line[:30]), self.assertRaises(ConfigError):
                parse_rules(line.encode())
        self.assertEqual(parse_rules(b".l   036500   archive")[0].days, 36500)

    def test_missing_directory_or_config(self):
        with self.assertRaises(MissingInput):
            run(MemoryFileSystem({}, conf=None))
        with self.assertRaises(MissingInput):
            sweep("nope", MemoryFileSystem({}), lambda: NOW, print)


if __name__ == "__main__":
    unittest.main()
