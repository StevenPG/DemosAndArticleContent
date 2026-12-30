// Command logtop prints the most expensive paths in a request log.
package main

import (
	"bufio"
	"cmp"
	"errors"
	"fmt"
	"io"
	"os"
	"slices"
	"strings"
)

const (
	topN = 5

	exitOutput = 1
	exitRead   = 3
	exitUsage  = 64
)

type stats struct {
	path                      string
	count, errors, total, max int64
}

type summary struct {
	paths      map[string]*stats
	lines, bad int64
}

// summarise reads the log from r one line at a time.
func summarise(r io.Reader) (*summary, error) {
	s := &summary{paths: make(map[string]*stats)}
	br := bufio.NewReaderSize(r, 64<<10)
	var p parser
	var long []byte // collects lines that do not fit in br's buffer

	for {
		line, err := br.ReadSlice('\n')
		if errors.Is(err, bufio.ErrBufferFull) {
			long = append(long, line...)
			continue
		}
		if err != nil && err != io.EOF {
			return nil, err
		}
		if len(long) > 0 {
			long = append(long, line...)
			line, long = long, long[:0]
		}
		if len(line) > 0 && line[len(line)-1] == '\n' {
			line = line[:len(line)-1]
		}
		if len(line) > 0 {
			s.add(&p, line)
		}
		if err == io.EOF {
			return s, nil
		}
	}
}

// add counts one non-empty line.
func (s *summary) add(p *parser, line []byte) {
	s.lines++
	rec, ok := p.parse(line)
	if !ok {
		s.bad++
		return
	}
	st := s.paths[string(rec.path)] // this lookup does not copy the path
	if st == nil {
		st = &stats{path: string(rec.path)}
		s.paths[st.path] = st
	}
	st.count++
	if rec.status >= 500 {
		st.errors++
	}
	st.total += rec.dur
	st.max = max(st.max, rec.dur)
}

// write prints the report.
func (s *summary) write(w io.Writer) error {
	all := make([]*stats, 0, len(s.paths))
	for _, st := range s.paths {
		all = append(all, st)
	}
	slices.SortFunc(all, func(a, b *stats) int {
		return cmp.Or(cmp.Compare(b.total, a.total), strings.Compare(a.path, b.path))
	})

	bw := bufio.NewWriter(w)
	for _, st := range all[:min(topN, len(all))] {
		fmt.Fprintf(bw, "%s count=%d errors=%d total=%d max=%d\n",
			st.path, st.count, st.errors, st.total, st.max)
	}
	fmt.Fprintf(bw, "lines=%d bad=%d\n", s.lines, s.bad)
	return bw.Flush()
}

func run(args []string, stdout, stderr io.Writer) int {
	if len(args) != 1 {
		fmt.Fprintln(stderr, "usage: logtop FILE")
		return exitUsage
	}
	f, err := os.Open(args[0])
	if err != nil {
		fmt.Fprintln(stderr, "logtop:", err)
		return exitRead
	}
	defer f.Close()

	s, err := summarise(f)
	if err != nil {
		fmt.Fprintln(stderr, "logtop:", err)
		return exitRead
	}
	if err := s.write(stdout); err != nil {
		fmt.Fprintln(stderr, "logtop:", err)
		return exitOutput
	}
	return 0
}

func main() {
	os.Exit(run(os.Args[1:], os.Stdout, os.Stderr))
}
