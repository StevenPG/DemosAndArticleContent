// Command sheet evaluates a tiny spreadsheet read from standard input.
package main

import (
	"bufio"
	"fmt"
	"io"
	"os"
)

func main() {
	os.Exit(run(os.Stdin, os.Stdout, os.Stderr))
}

// run evaluates the sheet read from in and returns the process exit status.
func run(in io.Reader, out, errOut io.Writer) int {
	data, err := io.ReadAll(in)
	if err != nil {
		fmt.Fprintln(errOut, "sheet: read:", err)
		return 1
	}
	defs, err := readSheet(string(data))
	if err != nil {
		fmt.Fprintln(errOut, "sheet:", err)
		return 2
	}
	w := bufio.NewWriter(out)
	for _, c := range evaluate(defs) {
		if c.result.err != "" {
			fmt.Fprintf(w, "%s = %s\n", c.name, c.result.err)
		} else {
			fmt.Fprintf(w, "%s = %d\n", c.name, c.result.value)
		}
	}
	if err := w.Flush(); err != nil {
		fmt.Fprintln(errOut, "sheet: write:", err)
		return 1
	}
	return 0
}
