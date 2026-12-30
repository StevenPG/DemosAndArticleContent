package main

import (
	"fmt"
	"strings"
	"testing"
)

func sheet(t *testing.T, input string) (string, string, int) {
	t.Helper()
	var out, errOut strings.Builder
	status := run(strings.NewReader(input), &out, &errOut)
	return out.String(), errOut.String(), status
}

func TestExpressions(t *testing.T) {
	const min = "(-9223372036854775807 - 1)"
	for expr, want := range map[string]string{
		"1 + 2 * 3": "7", "10 - 4 - 3": "3", "100 / 10 / 5": "2", "(1+2)*3": "9",
		"-7 / 2": "-3", "--3": "3", "2 * -3": "-6", "-(2+3)*4": "-20", "007": "7",
		"SUM(1, 2, 3)": "6", "MIN (4,-2,9)": "-2", "MAX(SUM(1,2), 2)": "3", "SUM(1)": "1",
		"": errParse, "+1": errParse, "1 +": errParse, "(1": errParse, "1)": errParse,
		"SUM()": errParse, "SUM(1,)": errParse, "(1,2)": errParse, "1,2": errParse,
		"sum(1)": errParse, "AVG(1)": errParse, "SUM + 1": errParse, "1 2": errParse,
		"A0": errParse, "A01": errParse, "AAAA1": errParse, "1 = 1": errParse,
		"9223372036854775807": "9223372036854775807",
		"9223372036854775808": errParse, "-9223372036854775808": errParse,
		"9223372036854775807 + 1": errOverflow, min: "-9223372036854775808",
		min + " - 1": errOverflow, "-" + min: errOverflow,
		min + " / -1": errOverflow, min + " * -1": errOverflow, "-1 * " + min: errOverflow,
		"4611686018427387904 * 2":         errOverflow,
		"SUM(9223372036854775807, 1, -1)": errOverflow,
		"SUM(9223372036854775807, -1, 1)": "9223372036854775807",
		"1/0":                             errDiv0,
		"1/0 + B1":                        errDiv0,
		"B1 + 1/0":                        errRef,
		"MAX(1, B1, 1/0)":                 errRef,
		strings.Repeat("(", 1000) + "1" + strings.Repeat(")", 1000): "1",
	} {
		got, _, status := sheet(t, "A1 = "+expr)
		if got != "A1 = "+want+"\n" || status != 0 {
			t.Errorf("%q: got %q status %d, want %s", expr, got, status, want)
		}
	}
}

func TestCyclesAndReferences(t *testing.T) {
	got, _, _ := sheet(t, `
A1 = A1
B1 = C1
C1 = B1
D1 = 1/0 + B1
E1 = Z9 + D1
F1 = 1/0
G1 = F1 + Z9
H1 = B1 +
I1 = H1
J1 = I1 + I1
`)
	want := "A1 = #CYCLE\nB1 = #CYCLE\nC1 = #CYCLE\nD1 = #CYCLE\nE1 = #CYCLE\n" +
		"F1 = #DIV0\nG1 = #DIV0\nH1 = #PARSE\nI1 = #PARSE\nJ1 = #PARSE\n"
	if got != want {
		t.Errorf("got:\n%s", got)
	}
}

func TestLinesAndOrder(t *testing.T) {
	got, _, status := sheet(t, "# c\n \t\n  # d\nAA1=1\n\tB10 = 2 \nB2=3\nZ1=4\nA1=5\nA1 = B2")
	want := "A1 = 3\nB2 = 3\nB10 = 2\nZ1 = 4\nAA1 = 1\n"
	if got != want || status != 0 {
		t.Errorf("status %d, got:\n%s", status, got)
	}
}

func TestBadLine(t *testing.T) {
	for _, line := range []string{"hello", "A0 = 1", "a1 = 1", "AAAA1 = 1", "A1234567 = 1", "A = 1", "1 = 1", "= 1", "A 1 = 1"} {
		out, errOut, status := sheet(t, "A1 = 1\n\n"+line+"\n")
		if out != "" || status != 2 || !strings.Contains(errOut, "line 3") {
			t.Errorf("%q: out %q, err %q, status %d", line, out, errOut, status)
		}
	}
}

func TestLongChain(t *testing.T) {
	var in strings.Builder
	for i := 1; i < 100000; i++ {
		fmt.Fprintf(&in, "A%d = A%d + 1\n", i, i+1)
	}
	in.WriteString("A100000 = 1\n")
	got, _, _ := sheet(t, in.String())
	if !strings.HasPrefix(got, "A1 = 100000\n") {
		t.Errorf("got %.40q", got)
	}
}
