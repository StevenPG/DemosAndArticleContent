import contextlib
import io
import os
import tempfile
import unittest

from app.__main__ import main, open_log, summarise
from app.parser import parse_line


def parse(line: bytes):
    """Parse a whole line; return (path, status, dur) or None."""
    fields = parse_line(line, 0, len(line))
    if fields is None:
        return None
    return line[fields.path_start : fields.path_end], fields.status, fields.dur


class ParseLineTest(unittest.TestCase):
    def test_valid_line_in_any_order_with_extra_keys(self) -> None:
        line = b"dur=15 user= status=200 path=/a x_1=y"
        self.assertEqual(parse(line), (b"/a", 200, 15))

    def test_quoted_values(self) -> None:
        line = b'path="/a b=c" status="503" dur="7" msg=""'
        self.assertEqual(parse(line), (b"/a b=c", 503, 7))

    def test_non_utf8_bytes(self) -> None:
        line = b"path=/\xff\x00 status=200 dur=1"
        self.assertEqual(parse(line), (b"/\xff\x00", 200, 1))

    def test_bad_spacing_and_syntax(self) -> None:
        good = b"path=/a status=200 dur=1"
        for line in (
            b" " + good,
            good + b" ",
            good.replace(b" ", b"  ", 1),
            good + b"\r",
            good + b" flag",
            good + b" =v",
            good + b" K=v",
            good + b" k=a=b",
            good + b' k=a"b',
            good + b' k="open',
            good + b' k="a"b',
            good + b' k="a\\"b"',
        ):
            with self.subTest(line=line):
                self.assertIsNone(parse(line))

    def test_duplicate_key(self) -> None:
        self.assertIsNone(parse(b"path=/a status=200 dur=1 k=1 k=2"))
        self.assertIsNone(parse(b"path=/a status=200 dur=1 path=/a"))

    def test_missing_or_empty_required_key(self) -> None:
        for line in (
            b"status=200 dur=1",
            b"path=/a dur=1",
            b"path=/a status=200",
            b"path= status=200 dur=1",
            b'path="" status=200 dur=1',
        ):
            with self.subTest(line=line):
                self.assertIsNone(parse(line))

    def test_status_and_dur_limits(self) -> None:
        for status in (b"100", b"599"):
            self.assertIsNotNone(parse(b"path=a dur=0 status=" + status))
        for status in (b"099", b"600", b"20", b"2000", b"2x0", b""):
            self.assertIsNone(parse(b"path=a dur=0 status=" + status))
        self.assertEqual(parse(b"path=a status=200 dur=" + b"9" * 18)[2], 10**18 - 1)
        for dur in (b"", b"-1", b"+1", b"1_0", b"1.5", b"1" * 19):
            self.assertIsNone(parse(b"path=a status=200 dur=" + dur))

    def test_line_inside_a_larger_buffer(self) -> None:
        buf = b'k="\npath=/a status=200 dur=12\n"'
        fields = parse_line(buf, 4, len(buf) - 2)
        self.assertEqual(buf[fields.path_start : fields.path_end], b"/a")
        self.assertEqual(fields.dur, 12)


class SummariseTest(unittest.TestCase):
    def test_totals_bad_and_empty_lines(self) -> None:
        log = (
            b"path=/a status=500 dur=5\n\nnonsense\n"
            b'path="/a" status=499 dur=9\n'
            b"path=/b status=200 dur=20"
        )
        self.assertEqual(
            summarise(log),
            b"/b count=1 errors=0 total=20 max=20\n"
            b"/a count=2 errors=1 total=14 max=9\n"
            b"lines=4 bad=1\n",
        )

    def test_top_five_with_ties_in_byte_order(self) -> None:
        log = b"".join(
            b"path=%s status=200 dur=1\n" % path
            for path in (b"\xff", b"f", b"b", b"a", b"B", b"aa")
        )
        names = [line.split()[0] for line in summarise(log).splitlines()[:-1]]
        self.assertEqual(names, [b"B", b"a", b"aa", b"b", b"f"])


class MainTest(unittest.TestCase):
    def run_main(self, argv: list[str]) -> tuple[int, bytes, str]:
        out = io.TextIOWrapper(io.BytesIO())
        err = io.StringIO()
        with contextlib.redirect_stdout(out), contextlib.redirect_stderr(err):
            code = main(argv)
        return code, out.buffer.getvalue(), err.getvalue()

    def test_reads_mapped_and_empty_files(self) -> None:
        with tempfile.TemporaryDirectory() as directory:
            name = os.path.join(directory, "log")
            for content, expected in (
                (b"", b"lines=0 bad=0\n"),
                (
                    b"path=/a status=200 dur=3\n",
                    b"/a count=1 errors=0 total=3 max=3\nlines=1 bad=0\n",
                ),
            ):
                with open(name, "wb") as file:
                    file.write(content)
                self.assertEqual(self.run_main([name]), (0, expected, ""))
                with open_log(name) as buf:
                    self.assertEqual(summarise(buf), expected)

    def test_unreadable_file(self) -> None:
        with tempfile.TemporaryDirectory() as directory:
            for name in (directory, os.path.join(directory, "missing")):
                code, out, err = self.run_main([name])
                self.assertEqual((code, out), (3, b""))
                self.assertTrue(err)

    def test_usage(self) -> None:
        for argv in ([], ["a", "b"]):
            code, out, err = self.run_main(argv)
            self.assertEqual((code, out), (64, b""))
            self.assertTrue(err)


if __name__ == "__main__":
    unittest.main()
