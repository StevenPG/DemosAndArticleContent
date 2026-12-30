package main

import (
	"fmt"
	"strings"
	"testing"
)

func runSheet(input string) (stdout, stderr string, status int) {
	var out, errOut strings.Builder
	status = run(strings.NewReader(input), &out, &errOut)
	return out.String(), errOut.String(), status
}

func TestExpressions(t *testing.T) {
	const maxInt = "9223372036854775807"
	const minInt = "(-" + maxInt + " - 1)"
	tests := []struct{ expr, want string }{
		{"1 + 2 * 3", "7"},
		{"(1+2)*3", "9"},
		{"10 - 4 - 3", "3"},
		{"100 / 10 / 5", "2"},
		{"-7 / 2", "-3"},
		{"--3", "3"},
		{"2 * -3", "-6"},
		{"\t SUM ( 1 ,2, 3 ) ", "6"},
		{"MIN(3, -1, 2)", "-1"},
		{"MAX(3)", "3"},
		{"007", "7"},
		{maxInt, maxInt},
		{minInt, "-9223372036854775808"},

		{"", "#PARSE"},
		{"+1", "#PARSE"},
		{"1 2", "#PARSE"},
		{"(1", "#PARSE"},
		{"1)", "#PARSE"},
		{"SUM()", "#PARSE"},
		{"SUM(1,)", "#PARSE"},
		{"sum(1)", "#PARSE"},
		{"AVG(1)", "#PARSE"},
		{"A01", "#PARSE"},
		{"ABCD1", "#PARSE"},
		{"A1000000", "#PARSE"},
		{"1 = 1", "#PARSE"},
		{"1\r", "#PARSE"},
		{"9223372036854775808", "#PARSE"},
		{"-9223372036854775808", "#PARSE"},

		{"B1", "#REF"},
		{"1/0", "#DIV0"},
		{maxInt + " + 1", "#OVERFLOW"},
		{minInt + " - 1", "#OVERFLOW"},
		{"-" + minInt, "#OVERFLOW"},
		{minInt + " / -1", "#OVERFLOW"},
		{minInt + " * -1", "#OVERFLOW"},
		{"-1 * " + minInt, "#OVERFLOW"},
		{"SUM(" + maxInt + ", 1, -1)", "#OVERFLOW"},
		{"SUM(" + maxInt + ", 1, 1/0)", "#OVERFLOW"},
		{"1/0 + B1", "#DIV0"},
		{"B1 + 1/0", "#REF"},
	}
	for _, tt := range tests {
		got, _, status := runSheet("A1 = " + tt.expr)
		if want := "A1 = " + tt.want + "\n"; got != want || status != 0 {
			t.Errorf("%q: got %q (status %d), want %q", tt.expr, got, status, want)
		}
	}
}

func TestSheet(t *testing.T) {
	input := `
  # comment
AA1 = 1
B10=A1
B2 = 1/0
A1 = A1
A1 = B2 + 1
Z1 = C1 + 1/0
C1 = D1
D1 = C1
E1 = 1/0 + E1
F1 = F1 +
G1 = F1
`
	want := `A1 = #DIV0
B2 = #DIV0
B10 = #DIV0
C1 = #CYCLE
D1 = #CYCLE
E1 = #CYCLE
F1 = #PARSE
G1 = #PARSE
Z1 = #CYCLE
AA1 = 1
`
	got, stderr, status := runSheet(input)
	if got != want || stderr != "" || status != 0 {
		t.Errorf("got status %d, stderr %q, output:\n%s", status, stderr, got)
	}
}

func TestFatalLines(t *testing.T) {
	for _, line := range []string{"hello", "a1 = 1", "A0 = 1", "A01 = 1", "ABCD1 = 1", "A1000000 = 1", "A 1 = 1", "= 1", "\r"} {
		stdout, stderr, status := runSheet("A1 = 1\n\n" + line + "\nA2 = 2\n")
		if stdout != "" || status != 2 || !strings.Contains(stderr, "line 3") {
			t.Errorf("%q: status %d, stdout %q, stderr %q", line, status, stdout, stderr)
		}
	}
}

func TestLimits(t *testing.T) {
	var chain strings.Builder
	for i := 1; i < 100000; i++ {
		fmt.Fprintf(&chain, "A%d = A%d + 1\n", i, i+1)
	}
	chain.WriteString("A100000 = 1\n")
	got, _, _ := runSheet(chain.String())
	if !strings.HasPrefix(got, "A1 = 100000\n") {
		t.Errorf("long chain: got %.40q", got)
	}

	nested := strings.Repeat("(", 100) + "1" + strings.Repeat(")", 100)
	if got, _, _ := runSheet("A1 = " + nested); got != "A1 = 1\n" {
		t.Errorf("nested parentheses: got %q", got)
	}
}
