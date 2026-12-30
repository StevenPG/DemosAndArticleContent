import unittest

from app.parser import parse_line


def parse(line: bytes):
    fields = parse_line(memoryview(line), 0, len(line))
    return None if fields is None else tuple(bytes(value) for value in fields)


class ParseLineTest(unittest.TestCase):
    def assert_bad(self, *lines: bytes) -> None:
        for line in lines:
            with self.subTest(line=line):
                self.assertIsNone(parse(line))

    def test_required_keys_in_any_order_with_extras(self) -> None:
        self.assertEqual(
            parse(b"dur=12 x_1= status=200 path=/a"), (b"/a", b"200", b"12")
        )

    def test_quoted_values(self) -> None:
        self.assertEqual(
            parse(b'path="/a b=c" status="404" dur="7" q=""'),
            (b"/a b=c", b"404", b"7"),
        )

    def test_non_utf8_bytes(self) -> None:
        self.assertEqual(parse(b"path=/\xff\x00 status=200 dur=1")[0], b"/\xff\x00")

    def test_fields_are_views_into_the_buffer(self) -> None:
        line = b"xx\npath=/a status=200 dur=1\nyy"
        buf = memoryview(line)
        fields = parse_line(buf, 3, len(line) - 3)
        for value in fields:
            self.assertIs(value.obj, line)
        self.assertEqual(fields.path, b"/a")
        self.assertEqual(fields.dur, b"1")

    def test_bad_spacing(self) -> None:
        good = b"path=/a status=200 dur=1"
        self.assert_bad(
            b" " + good, good + b" ", good.replace(b" ", b"  "),
            good.replace(b" ", b"\t"), b" ", b"",
        )

    def test_bad_syntax(self) -> None:
        tail = b" path=/a status=200 dur=1"
        self.assert_bad(
            b"A=1" + tail, b"a-b=1" + tail, b"=1" + tail, b"a" + tail,
            b"a=b=c" + tail, b'a=b"c' + tail, b'a="b' + tail, b'a="b"c' + tail,
            b'a="b""' + tail,
        )

    def test_duplicate_keys(self) -> None:
        self.assert_bad(
            b"path=/a status=200 dur=1 path=/b", b"a=1 a=2 path=/a status=200 dur=1"
        )

    def test_missing_keys(self) -> None:
        self.assert_bad(b"status=200 dur=1", b"path=/a dur=1", b"path=/a status=200")

    def test_path_must_not_be_empty(self) -> None:
        self.assert_bad(b"path= status=200 dur=1", b'path="" status=200 dur=1')

    def test_status_range(self) -> None:
        for status in (b"100", b"599"):
            self.assertIsNotNone(parse(b"path=/ dur=1 status=" + status))
        for status in (b"099", b"600", b"20", b"0200", b"2x0", b"200\r", b""):
            self.assert_bad(b"path=/ dur=1 status=" + status)

    def test_dur_digits(self) -> None:
        for dur in (b"0", b"9" * 18):
            self.assertIsNotNone(parse(b"path=/ status=200 dur=" + dur))
        for dur in (b"", b"1" * 19, b"-1", b"+1", b"1_0", b"1.5"):
            self.assert_bad(b"path=/ status=200 dur=" + dur)


if __name__ == "__main__":
    unittest.main()
