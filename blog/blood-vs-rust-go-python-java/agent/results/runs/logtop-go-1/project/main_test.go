package main

import (
	"bytes"
	"path/filepath"
	"strings"
	"testing"
)

func TestParseValid(t *testing.T) {
	tests := []struct {
		name, line, path string
		status           int
		dur              int64
	}{
		{"plain", "path=/a status=200 dur=15", "/a", 200, 15},
		{"any order, extra keys", `dur=0 x_1= status=599 q="" path=/b`, "/b", 599, 0},
		{"quoted with space and =", `path="/a b=c" status="100" dur="7"`, "/a b=c", 100, 7},
		{"non UTF-8", "path=\xff\xfe status=200 dur=1", "\xff\xfe", 200, 1},
		{"18 digits", "path=/ status=200 dur=999999999999999999", "/", 200, 999999999999999999},
	}
	var p parser
	for _, tt := range tests {
		rec, ok := p.parse([]byte(tt.line))
		if !ok || string(rec.path) != tt.path || rec.status != tt.status || rec.dur != tt.dur {
			t.Errorf("%s: got %q %d %d %v", tt.name, rec.path, rec.status, rec.dur, ok)
		}
	}
}

func TestParseBad(t *testing.T) {
	const ok = "path=/a status=200 dur=1"
	bad := []string{
		" " + ok, ok + " ", "path=/a  status=200 dur=1",
		ok + " k", ok + " =v", ok + " K=v", ok + " a-b=v", ok + " k==", ok + ` k=a"b`,
		ok + ` k="open`, ok + ` k="a"b`, ok + ` k="a"b=1`,
		ok + " path=/b", ok + " status=200", ok + " k=1 z=2 k=3",
		"status=200 dur=1", "path=/a dur=1", "path=/a status=200",
		"path= status=200 dur=1", `path="" status=200 dur=1`,
		"path=/a status=099 dur=1", "path=/a status=600 dur=1",
		"path=/a status=0200 dur=1", "path=/a status=20 dur=1", "path=/a status=2x0 dur=1",
		"path=/a status=200 dur=", "path=/a status=200 dur=-1", "path=/a status=200 dur=+1",
		"path=/a status=200 dur=1234567890123456789", ok + "\r",
	}
	var p parser
	for _, line := range bad {
		if _, ok := p.parse([]byte(line)); ok {
			t.Errorf("accepted %q", line)
		}
	}
}

func TestParseBorrows(t *testing.T) {
	line := []byte("path=/a status=200 dur=1")
	var p parser
	rec, ok := p.parse(line)
	if !ok || &rec.path[0] != &line[5] {
		t.Fatal("path is not a view into the line")
	}
}

func output(t *testing.T, input string) string {
	t.Helper()
	s, err := summarise(strings.NewReader(input))
	if err != nil {
		t.Fatal(err)
	}
	var out bytes.Buffer
	if err := s.write(&out); err != nil {
		t.Fatal(err)
	}
	return out.String()
}

func TestSummary(t *testing.T) {
	in := "path=b status=500 dur=5\n\nbad\npath=a status=499 dur=10\npath=b status=200 dur=5\n" +
		"path=f status=200 dur=1\npath=e status=200 dur=2\npath=d status=200 dur=3\npath=c status=200 dur=4"
	want := "a count=1 errors=0 total=10 max=10\n" +
		"b count=2 errors=1 total=10 max=5\n" +
		"c count=1 errors=0 total=4 max=4\n" +
		"d count=1 errors=0 total=3 max=3\n" +
		"e count=1 errors=0 total=2 max=2\n" +
		"lines=8 bad=1\n"
	if got := output(t, in); got != want {
		t.Fatalf("got:\n%s", got)
	}
}

func TestSummaryEmpty(t *testing.T) {
	if got := output(t, "\n\n"); got != "lines=0 bad=0\n" {
		t.Fatalf("got %q", got)
	}
}

func TestLongLines(t *testing.T) {
	long := strings.Repeat("x", 200_000)
	line := "path=" + long + " status=200 dur=1"
	want := long + " count=2 errors=0 total=2 max=1\nlines=2 bad=0\n"
	if got := output(t, line+"\n"+line); got != want {
		t.Fatalf("got %d bytes", len(got))
	}
}

func TestExitStatus(t *testing.T) {
	dir := t.TempDir()
	for _, tt := range []struct {
		args []string
		want int
	}{
		{nil, exitUsage},
		{[]string{"a", "b"}, exitUsage},
		{[]string{filepath.Join(dir, "missing")}, exitUnreadable},
		{[]string{dir}, exitUnreadable},
	} {
		var out, errOut bytes.Buffer
		if got := run(tt.args, &out, &errOut); got != tt.want || out.Len() != 0 || errOut.Len() == 0 {
			t.Errorf("run(%q) = %d, stdout %q", tt.args, got, out.String())
		}
	}
}
