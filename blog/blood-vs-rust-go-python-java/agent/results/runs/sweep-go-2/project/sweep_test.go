package main

import (
	"bytes"
	"errors"
	"io/fs"
	"maps"
	"path"
	"strings"
	"testing"
	"time"
)

// memFS is an in-memory FileSystem holding one tree of files and directories.
type memFS struct {
	files     map[string]string
	dirs      map[string]bool
	appendErr error
}

func newFS(conf string, names ...string) *memFS {
	m := &memFS{files: map[string]string{"d/retention.conf": conf}, dirs: map[string]bool{"d": true}}
	for _, n := range names {
		m.files["d/"+n] = n
	}
	return m
}

func (m *memFS) IsDir(p string) (bool, error) {
	if m.dirs[p] {
		return true, nil
	}
	if _, ok := m.files[p]; ok {
		return false, nil
	}
	return false, fs.ErrNotExist
}

func (m *memFS) ReadFile(p string) ([]byte, error) {
	data, ok := m.files[p]
	if !ok {
		return nil, fs.ErrNotExist
	}
	return []byte(data), nil
}

// ReadDir returns entries in map order, so sorting is left to the caller.
func (m *memFS) ReadDir(dir string) ([]Entry, error) {
	var out []Entry
	for p := range m.files {
		if path.Dir(p) == dir {
			out = append(out, Entry{path.Base(p), true})
		}
	}
	for p := range m.dirs {
		if path.Dir(p) == dir && p != dir {
			out = append(out, Entry{path.Base(p), false})
		}
	}
	return out, nil
}

func (m *memFS) MkdirAll(p string) error { m.dirs[p] = true; return nil }

func (m *memFS) Move(from, to string) error {
	if _, ok := m.files[to]; ok || m.dirs[to] {
		return fs.ErrExist
	}
	data, ok := m.files[from]
	if !ok || !m.dirs[path.Dir(to)] {
		return fs.ErrNotExist
	}
	m.files[to] = data
	delete(m.files, from)
	return nil
}

func (m *memFS) Remove(p string) error {
	if _, ok := m.files[p]; !ok {
		return fs.ErrNotExist
	}
	delete(m.files, p)
	return nil
}

func (m *memFS) Append(p string, data []byte) error {
	if m.appendErr != nil {
		return m.appendErr
	}
	m.files[p] += string(data)
	return nil
}

var testNow = time.Date(2026, 3, 11, 0, 30, 0, 0, time.UTC)

func sweep(m *memFS, args ...string) (int, string, string) {
	var out, errOut bytes.Buffer
	status := run(args, m, func() time.Time { return testNow }, &out, &errOut)
	return status, out.String(), errOut.String()
}

func check(t *testing.T, m *memFS, wantStatus int, wantOut string, args ...string) {
	t.Helper()
	status, out, errOut := sweep(m, args...)
	if status != wantStatus || out != wantOut {
		t.Errorf("run(%q) = %d, %q (stderr %q); want %d, %q", args, status, out, errOut, wantStatus, wantOut)
	}
}

func TestAgeBoundary(t *testing.T) {
	m := newFS(".log 10 delete\n",
		"a-2026-02-28.log", // 11 days
		"b-2026-03-01.log", // 10 days
		"c-2027-01-01.log") // future
	check(t, m, 0, "delete a-2026-02-28.log\narchived=0 deleted=1 kept=2 ignored=0\n", "d")
	if _, ok := m.files["d/b-2026-03-01.log"]; !ok {
		t.Error("file exactly DAYS old was removed")
	}
}

func TestAgeUsesUTCDate(t *testing.T) {
	m := newFS(".log 0 delete\n", "a-2026-03-10.log")
	var out bytes.Buffer
	// Still 10 March locally, but already 11 March in UTC.
	local := testNow.In(time.FixedZone("west", -5*3600))
	run([]string{"d"}, m, func() time.Time { return local }, &out, &out)
	if !strings.HasPrefix(out.String(), "delete ") {
		t.Errorf("output %q", out.String())
	}
}

func TestVeryOldDate(t *testing.T) {
	m := newFS(".log 36500 delete\n", "a-0001-01-01.log")
	check(t, m, 0, "delete a-0001-01-01.log\narchived=0 deleted=1 kept=0 ignored=0\n", "d")
}

func TestArchiveCollision(t *testing.T) {
	const name = "a-2026-01-01.log"
	m := newFS(".log 1 archive\n", name)
	m.dirs["d/archive"] = true
	m.files["d/archive/"+name] = "old"
	m.dirs["d/archive/"+name+".1"] = true
	check(t, m, 0, "archive "+name+"\narchived=1 deleted=0 kept=0 ignored=0\n", "d")
	if m.files["d/archive/"+name] != "old" || m.files["d/archive/"+name+".2"] != name {
		t.Errorf("files: %v", m.files)
	}
}

func TestDryRunMatchesRealRunAndChangesNothing(t *testing.T) {
	m := newFS(".log 1 archive\n.tmp 1 delete\n", "b-2026-01-01.tmp", "a-2026-01-01.log")
	files, dirs := maps.Clone(m.files), maps.Clone(m.dirs)
	want := "archive a-2026-01-01.log\ndelete b-2026-01-01.tmp\narchived=1 deleted=1 kept=0 ignored=0\n"
	check(t, m, 0, want, "--dry-run", "d")
	if !maps.Equal(files, m.files) || !maps.Equal(dirs, m.dirs) {
		t.Errorf("dry run changed the file system: %v %v", m.files, m.dirs)
	}
	check(t, m, 0, want, "d")
	stamp := "1773189000"
	wantLog := stamp + " archive a-2026-01-01.log\n" + stamp + " delete b-2026-01-01.tmp\n"
	if got := m.files["d/sweep.log"]; got != wantLog {
		t.Errorf("log = %q, want %q", got, wantLog)
	}
}

func TestWhichFilesMatch(t *testing.T) {
	m := newFS("# comment\n\n.gz 36500 delete\n.tar.gz 1 delete\n.tar.gz 36500 archive\n",
		"x-2026-01-01.tar.gz", // first rule whose suffix is exact
		"-2026-01-01.gz",      // empty stem
		"a-2026-02-30.gz",     // not a real date
		"a-2026-01-01.old.gz", // suffix is .old.gz
		"a-2026-1-1.gz",       // wrong date shape
		"a_2026-01-01.gz",     // no hyphen before the date
		"sweep.log", "plain.txt")
	m.dirs["d/sub-2026-01-01.gz"] = true
	check(t, m, 0, "delete x-2026-01-01.tar.gz\narchived=0 deleted=1 kept=0 ignored=6\n", "d")
}

func TestInvalidRules(t *testing.T) {
	for _, bad := range []string{
		"log 1 delete", ". 1 delete", ".log -1 delete", ".log +1 delete", ".log 36501 delete",
		".log 99999999999999999999 delete", ".log 1.5 delete", ".log 1 remove", ".log 1",
		".log 1 delete extra", ".log\t1\tdelete", " # indented",
	} {
		m := newFS(".log 0 delete\n"+bad+"\nalso bad\n", "a-2026-01-01.log")
		status, out, errOut := sweep(m, "d")
		if status != 2 || out != "" || !strings.HasPrefix(errOut, "retention.conf:2: ") {
			t.Errorf("%q: status %d, stdout %q, stderr %q", bad, status, out, errOut)
		}
		if len(m.files) != 2 {
			t.Errorf("%q: files changed", bad)
		}
	}
}

func TestMissingAndUsage(t *testing.T) {
	check(t, newFS(""), 3, "", "nope")
	check(t, newFS(""), 3, "", "")
	check(t, newFS(""), 3, "", "d/retention.conf")
	check(t, &memFS{dirs: map[string]bool{"d": true}}, 3, "", "d")
	for _, args := range [][]string{nil, {"--dry-run"}, {"d", "d"}, {"d", "--dry-run"}, {"-n"}} {
		check(t, newFS(""), 64, "", args...)
	}
}

func TestIOError(t *testing.T) {
	m := newFS(".log 1 delete\n", "a-2026-01-01.log", "b-2026-01-01.log")
	m.appendErr = errors.New("disk full")
	check(t, m, 1, "delete a-2026-01-01.log\n", "d")
	if _, ok := m.files["d/b-2026-01-01.log"]; !ok {
		t.Error("continued after an I/O error")
	}
}
