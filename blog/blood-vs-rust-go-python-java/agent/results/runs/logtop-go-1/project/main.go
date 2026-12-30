// Command logtop summarises a request log by its most expensive paths.
package main

import (
	"bufio"
	"cmp"
	"fmt"
	"io"
	"os"
	"slices"
	"strings"
)

const (
	exitUnreadable = 3
	exitUsage      = 64
	topPaths       = 5
)

type stats struct {
	path                      string
	count, errors, total, max int64
}

type summary struct {
	paths      map[string]*stats
	lines, bad int64
	parser     parser
}

func (s *summary) add(line []byte) {
	if len(line) == 0 {
		return
	}
	s.lines++
	rec, ok := s.parser.parse(line)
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

// summarise streams the log, holding only one line at a time.
func summarise(r io.Reader) (*summary, error) {
	s := &summary{paths: make(map[string]*stats)}
	br := bufio.NewReaderSize(r, 64*1024)
	var long []byte // assembles lines which do not fit in br's buffer
	for {
		chunk, err := br.ReadSlice('\n')
		if err == bufio.ErrBufferFull {
			long = append(long, chunk...)
			continue
		}
		if err != nil && err != io.EOF {
			return nil, err
		}
		line := chunk
		if len(long) > 0 {
			long = append(long, chunk...)
			line, long = long, long[:0]
		}
		if n := len(line); n > 0 && line[n-1] == '\n' {
			line = line[:n-1]
		}
		s.add(line)
		if err == io.EOF {
			return s, nil
		}
	}
}

func (s *summary) write(w io.Writer) error {
	all := make([]*stats, 0, len(s.paths))
	for _, st := range s.paths {
		all = append(all, st)
	}
	slices.SortFunc(all, func(a, b *stats) int {
		return cmp.Or(cmp.Compare(b.total, a.total), strings.Compare(a.path, b.path))
	})
	bw := bufio.NewWriter(w)
	for _, st := range all[:min(len(all), topPaths)] {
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
		return exitUnreadable
	}
	defer f.Close()
	s, err := summarise(f)
	if err != nil {
		fmt.Fprintln(stderr, "logtop:", err)
		return exitUnreadable
	}
	if err := s.write(stdout); err != nil {
		fmt.Fprintln(stderr, "logtop:", err)
		return 1
	}
	return 0
}

func main() {
	os.Exit(run(os.Args[1:], os.Stdout, os.Stderr))
}
