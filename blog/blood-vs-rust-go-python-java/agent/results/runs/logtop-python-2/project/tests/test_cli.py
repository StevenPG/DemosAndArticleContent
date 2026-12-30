import os
import subprocess
import sys
import tempfile
import unittest

from app.summary import report

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))


def run(*args: str) -> subprocess.CompletedProcess:
    return subprocess.run(
        [sys.executable, "-m", "app", *args], cwd=ROOT, capture_output=True
    )


class ReportTest(unittest.TestCase):
    def test_totals_bad_lines_and_empty_lines(self) -> None:
        data = (
            b"path=/a status=500 dur=5\n\nnonsense\n"
            b'path="/a" status=499 dur=9'
        )
        self.assertEqual(
            report(data), b"/a count=2 errors=1 total=14 max=9\nlines=3 bad=1\n"
        )

    def test_top_five_with_ties_in_byte_order(self) -> None:
        data = b"".join(
            b"path=%s status=200 dur=%d\n" % (path, dur)
            for path, dur in [
                (b"f", 1), (b"e", 2), (b"\xff", 3), (b"b", 3), (b"B", 3), (b"z", 9)
            ]
        )
        names = [line.split()[0] for line in report(data).splitlines()[:-1]]
        self.assertEqual(names, [b"z", b"B", b"b", b"\xff", b"e"])


class CommandTest(unittest.TestCase):
    def run_on(self, content: bytes) -> subprocess.CompletedProcess:
        with tempfile.TemporaryDirectory() as directory:
            name = os.path.join(directory, "log")
            with open(name, "wb") as file:
                file.write(content)
            return run(name)

    def test_success(self) -> None:
        result = self.run_on(b"path=/\xfe status=200 dur=1\n")
        self.assertEqual(result.returncode, 0)
        self.assertEqual(
            result.stdout, b"/\xfe count=1 errors=0 total=1 max=1\nlines=1 bad=0\n"
        )

    def test_empty_file(self) -> None:
        result = self.run_on(b"")
        self.assertEqual((result.returncode, result.stdout), (0, b"lines=0 bad=0\n"))

    def test_unreadable(self) -> None:
        for name in ("no-such-file", "tests"):
            result = run(name)
            self.assertEqual((result.returncode, result.stdout), (3, b""))
            self.assertTrue(result.stderr)

    def test_usage(self) -> None:
        for args in ((), ("a", "b")):
            result = run(*args)
            self.assertEqual((result.returncode, result.stdout), (64, b""))
            self.assertTrue(result.stderr)


if __name__ == "__main__":
    unittest.main()
