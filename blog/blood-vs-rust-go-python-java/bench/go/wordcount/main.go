// Counts words split on ASCII whitespace and prints the ten most common.
// The map lookup does not allocate, so a word is copied only when it is first seen.
package main

import (
	"bufio"
	"cmp"
	"fmt"
	"os"
	"slices"
)

type entry struct {
	word  string
	count uint64
}

func isSpace(c byte) bool { return c == ' ' || (c >= 9 && c <= 13) }

func main() {
	data, err := os.ReadFile(os.Args[1])
	if err != nil {
		fmt.Fprintln(os.Stderr, err)
		os.Exit(1)
	}
	index := map[string]int{}
	var entries []entry
	for i := 0; i < len(data); {
		for i < len(data) && isSpace(data[i]) {
			i++
		}
		start := i
		for i < len(data) && !isSpace(data[i]) {
			i++
		}
		if i == start {
			break
		}
		if at, ok := index[string(data[start:i])]; ok {
			entries[at].count++
		} else {
			w := string(data[start:i])
			index[w] = len(entries)
			entries = append(entries, entry{w, 1})
		}
	}
	slices.SortFunc(entries, func(a, b entry) int {
		return cmp.Or(cmp.Compare(b.count, a.count), cmp.Compare(a.word, b.word))
	})
	out := bufio.NewWriter(os.Stdout)
	defer out.Flush()
	for _, e := range entries[:min(10, len(entries))] {
		fmt.Fprintln(out, e.word, e.count)
	}
}
