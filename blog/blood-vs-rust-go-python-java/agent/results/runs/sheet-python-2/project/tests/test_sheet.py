import pathlib
import subprocess
import sys
import unittest

from app.sheet import SheetError, run

ROOT = pathlib.Path(__file__).resolve().parent.parent


def value(expression, *others):
    output = run("\n".join([f"Z9 = {expression}", *others]))
    return dict(line.split(" = ") for line in output.splitlines())["Z9"]


class ExpressionTest(unittest.TestCase):
    def check(self, cases):
        for expression, expected in cases.items():
            with self.subTest(expression=expression[:80]):
                self.assertEqual(value(expression), expected)

    def test_arithmetic(self):
        self.check({
            "1 + 2 * 3": "7",
            "(1+2)*3": "9",
            "10 - 4 - 3": "3",
            "100 / 5 / 2": "10",
            "--3": "3",
            "2 * -3": "-6",
            "-7 / 2": "-3",
            "7 / -2": "-3",
            "007": "7",
        })

    def test_functions(self):
        self.check({
            "SUM(1, 2, 3)": "6",
            "MIN (4, -2, 9)": "-2",
            "MAX(1, SUM(2, MIN(3, 4)) * 2)": "10",
            "-SUM(5)": "-5",
        })

    def test_parse_errors(self):
        bad = ["", "+1", "1 +", "(1", "1)", "()", "1 2", "(1, 2)", "SUM()", "SUM(1,)",
               "SUM 1", "sum(1)", "AVG(1)", "A0", "A01", "ABCD1", "A1234567", "1.5",
               "1 = 1", "9223372036854775808", "9" * 5000]
        self.check({expression: "#PARSE" for expression in bad})

    def test_overflow_and_division(self):
        self.check({
            "9223372036854775807": "9223372036854775807",
            "-9223372036854775807 - 1": "-9223372036854775808",
            "9223372036854775807 + 1": "#OVERFLOW",
            "-(-9223372036854775807 - 1)": "#OVERFLOW",
            "(-9223372036854775807 - 1) / -1": "#OVERFLOW",
            "SUM(9223372036854775807, 1, -1)": "#OVERFLOW",
            "SUM(9223372036854775807, 1, 1/0)": "#OVERFLOW",
            "1 / 0": "#DIV0",
            "1/0 + A1": "#DIV0",
            "A1 + 1/0": "#REF",
        })

    def test_deep_nesting(self):
        self.check({
            "(" * 100 + "1" + ")" * 100: "1",
            "SUM(" * 100 + "1" + ")" * 100: "1",
            "-" * 10000 + "1": "1",
        })


class SheetTest(unittest.TestCase):
    def test_order_comments_and_redefinition(self):
        text = "  # note\n \t\nAA1 = 1\nB10=2\n\tB2 = 3 \nZ1 = 4\nA1 = 5\nA1 = B2\n"
        self.assertEqual(run(text), "A1 = 3\nB2 = 3\nB10 = 2\nZ1 = 4\nAA1 = 1\n")

    def test_cycle_takes_priority(self):
        text = "A1 = 1/0 + B1\nB1 = C1\nC1 = B1\nD1 = D1\nE1 = 1/0\nF1 = E1\n"
        self.assertEqual(
            run(text),
            "A1 = #CYCLE\nB1 = #CYCLE\nC1 = #CYCLE\nD1 = #CYCLE\nE1 = #DIV0\nF1 = #DIV0\n",
        )

    def test_parse_cell_has_no_references(self):
        self.assertEqual(run("A1 = A1 +\nB1 = A1\n"), "A1 = #PARSE\nB1 = #PARSE\n")

    def test_long_chain(self):
        lines = [f"A{i} = A{i + 1} + 1" for i in range(1, 50000)] + ["A50000 = 1"]
        self.assertTrue(run("\n".join(lines)).startswith("A1 = 50000\n"))

    def test_bad_lines(self):
        for line in ["hello", "a1 = 1", "A0 = 1", "A01 = 1", "ABCD1 = 1", "= 1", "A 1 = 1"]:
            with self.subTest(line=line), self.assertRaisesRegex(SheetError, "line 2"):
                run(f"A1 = 1\n{line}\n")


class ProgramTest(unittest.TestCase):
    def invoke(self, data):
        return subprocess.run(
            [sys.executable, "-m", "app"], input=data, capture_output=True, cwd=ROOT
        )

    def test_success(self):
        result = self.invoke(b"# \xff\r\nA1 = 2\r\n")
        self.assertEqual((result.returncode, result.stdout), (0, b"A1 = 2\n"))

    def test_fatal_error(self):
        result = self.invoke(b"A1 = 1\n\noops\n")
        self.assertEqual((result.returncode, result.stdout), (2, b""))
        self.assertIn(b"3", result.stderr)


if __name__ == "__main__":
    unittest.main()
