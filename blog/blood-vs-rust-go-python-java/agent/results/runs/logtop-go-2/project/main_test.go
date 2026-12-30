package main

import (
	"bytes"
	"fmt"
	"os"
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
		{"plain", "path=/a status=200 dur=5", "/a", 200, 5},
		{"any order and extra keys", "dur=7 x_1=y status=599 path=/b e=", "/b", 599, 7},
		{"quoted", `path="/a b=c" status="100" dur="0" m=""`, "/a b=c", 100, 0},
		{"non UTF-8", "path=\xff\xfe\t status=500 dur=999999999999999999", "\xff\xfe\t", 500, 999999999999999999},
	}
	var p parser
	for _, tt := range tests {
		t.Run(tt.name, func(t *testing.T) {
			rec, ok := p.parse([]byte(tt.line))
			if !ok || string(rec.path) != tt.path || rec.status != tt.status || rec.dur != tt.dur {
				t.Fatalf("parse(%q) = %q %d %d %v", tt.line, rec.path, rec.status, rec.dur, ok)
			}
		})
	}
}

func TestParseBad(t *testing.T) {
	const base = "path=/a status=200 dur=1"
	lines := []string{
		" " + base, base + " ", strings.Replace(base, " ", "  ", 1), base + "\r",
		"status=200 dur=1", "path=/a dur=1", "path=/a status=200",
		"path= status=200 dur=1", `path="" status=200 dur=1`,
		"path=/a status=099 dur=1", "path=/a status=600 dur=1",
		"path=/a status=20 dur=1", "path=/a status=0200 dur=1",
		"path=/a status=200 dur=", "path=/a status=200 dur=-1",
		"path=/a status=200 dur=1234567890123456789",
		base + " K=v", base + " =v", base + " k", base + " a-b=1",
		base + " k=a=b", base + ` k=a"b`, base + ` k="open`,
		base + ` k="a"b`, base + ` k="a"b=1`,
		base + " path=/b", base + " k=1 k=2",
	}
	var p parser
	for _, line := range lines {
		if _, ok := p.parse([]byte(line)); ok {
			t.Errorf("parse(%q) accepted a bad line", line)
		}
	}
}

func TestParseManyKeys(t *testing.T) {
	line := "path=/a status=200 dur=1"
	for i := range 100 {
		line += fmt.Sprintf(" k%d=v", i)
	}
	var p parser
	if _, ok := p.parse([]byte(line)); !ok {
		t.Error("rejected distinct keys")
	}
	if _, ok := p.parse([]byte(line + " k50=v")); ok {
		t.Error("accepted a duplicate key")
	}
}

func TestParseBorrows(t *testing.T) {
	line := []byte("path=/a status=200 dur=1")
	var p parser
	rec, _ := p.parse(line)
	line[6] = 'z'
	if string(rec.path) != "/z" {
		t.Fatalf("path was copied: %q", rec.path)
	}
}

func report(t *testing.T, input string) string {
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

func TestReport(t *testing.T) {
	input := "path=f status=200 dur=1\n\n" +
		"path=b status=200 dur=10\n" +
		"path=a status=499 dur=4\n" +
		"path=a status=500 dur=6\n" +
		"garbage\n" +
		"path=c status=200 dur=3\n" +
		"path=d status=200 dur=2\n" +
		"path=e status=200 dur=2" // no final newline
	want := "a count=2 errors=1 total=10 max=6\n" +
		"b count=1 errors=0 total=10 max=10\n" +
		"c count=1 errors=0 total=3 max=3\n" +
		"d count=1 errors=0 total=2 max=2\n" +
		"e count=1 errors=0 total=2 max=2\n" +
		"lines=8 bad=1\n"
	if got := report(t, input); got != want {
		t.Fatalf("got:\n%swant:\n%s", got, want)
	}
	if got := report(t, ""); got != "lines=0 bad=0\n" {
		t.Fatalf("empty input: %q", got)
	}
}

func TestLongLines(t *testing.T) {
	// Around and well beyond the read buffer size.
	for _, n := range []int{65535, 65536, 65537, 300000} {
		path := strings.Repeat("x", n)
		line := "path=" + path + " status=200 dur=1"
		want := path + " count=2 errors=0 total=2 max=1\nlines=2 bad=0\n"
		if got := report(t, line+"\n"+line); got != want {
			t.Errorf("length %d: wrong report", n)
		}
	}
}

func TestExitStatus(t *testing.T) {
	dir := t.TempDir()
	file := filepath.Join(dir, "log")
	if err := os.WriteFile(file, nil, 0o600); err != nil {
		t.Fatal(err)
	}
	tests := []struct {
		args []string
		want int
	}{
		{nil, exitUsage},
		{[]string{file, file}, exitUsage},
		{[]string{filepath.Join(dir, "missing")}, exitRead},
		{[]string{dir}, exitRead},
		{[]string{file}, 0},
	}
	for _, tt := range tests {
		var out, errOut bytes.Buffer
		if got := run(tt.args, &out, &errOut); got != tt.want {
			t.Errorf("run(%q) = %d, want %d", tt.args, got, tt.want)
		}
		if tt.want != 0 && (out.Len() != 0 || errOut.Len() == 0) {
			t.Errorf("run(%q): stdout %q, stderr %q", tt.args, out.String(), errOut.String())
		}
	}
}
