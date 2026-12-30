// Command sheet evaluates a tiny spreadsheet read from standard input.
// See TASK.md for the input language.
package main

import (
	"bufio"
	"fmt"
	"io"
	"os"
	"slices"
	"strings"
)

func run(stdin io.Reader, stdout, stderr io.Writer) int {
	input, err := io.ReadAll(stdin)
	if err != nil {
		fmt.Fprintf(stderr, "sheet: reading input: %v\n", err)
		return 1
	}
	cells, err := readSheet(string(input))
	if err != nil {
		fmt.Fprintf(stderr, "sheet: %v\n", err)
		return 2
	}
	results := evaluate(cells)

	names := make([]string, 0, len(results))
	for name := range results {
		names = append(names, name)
	}
	slices.SortFunc(names, compareNames)

	out := bufio.NewWriter(stdout)
	for _, name := range names {
		fmt.Fprintf(out, "%s = %s\n", name, results[name])
	}
	if err := out.Flush(); err != nil {
		fmt.Fprintf(stderr, "sheet: writing output: %v\n", err)
		return 1
	}
	return 0
}

// readSheet maps each defined cell to the text of its last definition.
func readSheet(input string) (map[string]string, error) {
	cells := make(map[string]string)
	for i, line := range strings.Split(input, "\n") {
		trimmed := strings.Trim(line, " \t")
		if trimmed == "" || trimmed[0] == '#' {
			continue
		}
		name, expr, found := strings.Cut(trimmed, "=")
		name = strings.TrimRight(name, " \t")
		if !found || !validName(name) {
			return nil, fmt.Errorf("line %d: expected NAME = EXPR", i+1)
		}
		cells[name] = expr
	}
	return cells, nil
}

// splitName splits a cell name into its column letters and row digits.
func splitName(name string) (column, row string) {
	i := 0
	for i < len(name) && isUpper(name[i]) {
		i++
	}
	return name[:i], name[i:]
}

func validName(name string) bool {
	column, row := splitName(name)
	if len(column) < 1 || len(column) > 3 || len(row) < 1 || len(row) > 6 || row[0] == '0' {
		return false
	}
	for i := 0; i < len(row); i++ {
		if !isDigit(row[i]) {
			return false
		}
	}
	return true
}

// compareNames orders valid cell names by column, then by row number.
// Rows have no leading zeros, so a shorter row is a smaller number.
func compareNames(a, b string) int {
	ac, ar := splitName(a)
	bc, br := splitName(b)
	if len(ac) != len(bc) {
		return len(ac) - len(bc)
	}
	if c := strings.Compare(ac, bc); c != 0 {
		return c
	}
	if len(ar) != len(br) {
		return len(ar) - len(br)
	}
	return strings.Compare(ar, br)
}

func isUpper(c byte) bool { return c >= 'A' && c <= 'Z' }

func isDigit(c byte) bool { return c >= '0' && c <= '9' }

func main() {
	os.Exit(run(os.Stdin, os.Stdout, os.Stderr))
}
