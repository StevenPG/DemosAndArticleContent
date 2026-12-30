import os
import subprocess
import sys
import unittest

from app.sheet import InputError, render

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
MAX = "9223372036854775807"


def value(expr, *others):
    """Result of Z9 = expr, given other definition lines."""
    output = render("\n".join([*others, f"Z9 = {expr}"]))
    results = dict(line.split(" = ") for line in output.splitlines())
    return results["Z9"]


class ExpressionTest(unittest.TestCase):
    def test_arithmetic(self):
        cases = {
            "1 + 2 * 3": "7",
            "(1 + 2) * 3": "9",
            "10 - 3 - 2": "5",
            "100 / 10 / 5": "2",
            "-7 / 2": "-3",
            "7 / -2": "-3",
            "--3": "3",
            "2 * -3": "-6",
            "\t007\t": "7",
            "SUM (1, 2, 3) * 2": "12",
            "MIN(4, -(2), 9)": "-2",
            "MAX(SUM(1), MIN(8, 5))": "5",
        }
        for expr, expected in cases.items():
            with self.subTest(expr=expr):
                self.assertEqual(value(expr), expected)

    def test_parse_errors(self):
        cases = [
            "", "+1", "1 +", "1 2", "(1", "1)", "()", "(1, 2)", "SUM()",
            "SUM(1,)", "SUM", "SUM 1", "sum(1)", "AVG(1)", "A0", "A01",
            "ABCD1", "A1234567", "a1", "1 = 1", "1 # note", "1\r",
            "9223372036854775808", "9" * 5000,
        ]
        for expr in cases:
            with self.subTest(expr=expr[:30]):
                self.assertEqual(value(expr), "#PARSE")

    def test_function_name_with_row_is_a_reference(self):
        self.assertEqual(value("SUM1 + MAX2", "SUM1 = 1", "MAX2 = 2"), "3")

    def test_overflow(self):
        for expr in [
            f"{MAX} + 1",
            f"-{MAX} - 2",
            f"-(-{MAX} - 1)",
            f"(-{MAX} - 1) / -1",
            f"{MAX} * 2 - {MAX}",
            f"SUM({MAX}, 1, -1)",
        ]:
            with self.subTest(expr=expr):
                self.assertEqual(value(expr), "#OVERFLOW")
        self.assertEqual(value(f"-{MAX} - 1"), "-9223372036854775808")

    def test_first_error_wins(self):
        self.assertEqual(value("1/0 + B1"), "#DIV0")
        self.assertEqual(value("B1 + 1/0"), "#REF")
        self.assertEqual(value(f"SUM({MAX}, 1, 1/0)"), "#OVERFLOW")
        self.assertEqual(value("MAX(A1, B1)", "A1 = )"), "#PARSE")

    def test_deep_nesting(self):
        self.assertEqual(value("(" * 100 + "1" + ")" * 100), "1")
        self.assertEqual(value("SUM(" * 5000 + "1" + ")" * 5000), "1")
        self.assertEqual(value("-" * 5000 + "1"), "1")


class SheetTest(unittest.TestCase):
    def test_cycles_take_priority(self):
        text = "A1 = 1/0 + B1\nB1 = C1\nC1 = B1\nD1 = D1\nE1 = A1\n"
        self.assertEqual(
            render(text),
            "".join(f"{name}1 = #CYCLE\n" for name in "ABCDE"),
        )

    def test_parse_cell_has_no_references(self):
        self.assertEqual(render("A1 = A1 +"), "A1 = #PARSE\n")

    def test_order_comments_and_redefinition(self):
        text = "AA1=1\n  # c = d\n \t\nB10 = 2\nB2=3\n\tZ1\t=\t4\nA1 = A1\nA1 = 5"
        self.assertEqual(render(text), "A1 = 5\nB2 = 3\nB10 = 2\nZ1 = 4\nAA1 = 1\n")

    def test_bad_lines(self):
        for line in ["A1", "A0 = 1", "a1 = 1", "A 1 = 1", "= 1", "ABCD1 = 1", "\r"]:
            with self.subTest(line=line):
                with self.assertRaises(InputError) as caught:
                    render(f"A1 = 1\n\n{line}\nbad")
                self.assertEqual(caught.exception.line_number, 3)

    def test_long_chain(self):
        lines = [f"A{i} = A{i + 1} + 1" for i in range(1, 50000)]
        output = render("\n".join([*lines, "A50000 = 1"]))
        self.assertTrue(output.startswith("A1 = 50000\n"))


class CommandTest(unittest.TestCase):
    def run_app(self, data):
        return subprocess.run(
            [sys.executable, "-m", "app"], input=data, capture_output=True, cwd=ROOT
        )

    def test_success(self):
        done = self.run_app(b"# \xff\nA1 = 1/0\n")
        self.assertEqual((done.returncode, done.stdout), (0, b"A1 = #DIV0\n"))

    def test_fatal_error(self):
        done = self.run_app(b"A1 = 1\noops\n")
        self.assertEqual((done.returncode, done.stdout), (2, b""))
        self.assertIn(b"line 2", done.stderr)


if __name__ == "__main__":
    unittest.main()
