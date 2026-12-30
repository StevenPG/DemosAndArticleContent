package main

import (
	"errors"
	"io/fs"
	"maps"
	"path"
	"strings"
	"testing"
	"time"
)

// memFS is an in-memory FileSystem holding one directory tree rooted at "d".
type memFS struct {
	files     map[string]string
	dirs      map[string]bool
	removeErr error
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
	s, ok := m.files[p]
	if !ok {
		return nil, fs.ErrNotExist
	}
	return []byte(s), nil
}

func (m *memFS) RegularFiles(dir string) ([]string, error) {
	var names []string
	for p := range m.files { // map order is random, so sorting is exercised
		if path.Dir(p) == dir {
			names = append(names, path.Base(p))
		}
	}
	return names, nil
}

func (m *memFS) Remove(p string) error {
	if m.removeErr != nil {
		return m.removeErr
	}
	delete(m.files, p)
	return nil
}

func (m *memFS) Mkdir(p string) error {
	if _, ok := m.files[p]; ok {
		return errors.New("not a directory")
	}
	m.dirs[p] = true
	return nil
}

func (m *memFS) Move(from, to string) error {
	if _, ok := m.files[to]; ok || m.dirs[to] {
		return fs.ErrExist
	}
	m.files[to] = m.files[from]
	delete(m.files, from)
	return nil
}

func (m *memFS) Append(p string, data []byte) error {
	m.files[p] += string(data)
	return nil
}

var testNow = time.Date(2026, 3, 10, 23, 59, 0, 0, time.UTC)

func clock() time.Time { return testNow }

func runTest(m *memFS, args ...string) (status int, stdout, stderr string) {
	var out, errOut strings.Builder
	status = run(args, m, clock, &out, &errOut)
	return status, out.String(), errOut.String()
}

func check(t *testing.T, m *memFS, wantStatus int, wantOut string, args ...string) {
	t.Helper()
	status, out, errOut := runTest(m, args...)
	if status != wantStatus || out != wantOut {
		t.Fatalf("status %d, stdout %q, stderr %q; want status %d, stdout %q",
			status, out, errOut, wantStatus, wantOut)
	}
}

func TestAgeBoundary(t *testing.T) {
	m := newFS(".log 7 delete", "a-2026-03-02.log", "b-2026-03-03.log", "c-2027-01-01.log")
	check(t, m, 0, "delete a-2026-03-02.log\narchived=0 deleted=1 kept=2 ignored=0\n", "d")
}

func TestTodayIsUTC(t *testing.T) {
	m := newFS(".log 0 delete", "a-2026-03-09.log")
	// Already 2026-03-10 locally, but still 2026-03-09 in UTC.
	local := func() time.Time {
		return time.Date(2026, 3, 10, 1, 0, 0, 0, time.FixedZone("east", 5*3600))
	}
	var out strings.Builder
	run([]string{"d"}, m, local, &out, &out)
	if want := "archived=0 deleted=0 kept=1 ignored=0\n"; out.String() != want {
		t.Fatalf("got %q", out.String())
	}
}

func TestArchiveCollision(t *testing.T) {
	const name = "a-2026-01-01.log"
	m := newFS(".log 1 archive", name)
	m.dirs["d/archive"] = true
	m.files["d/archive/"+name] = "old"
	m.files["d/archive/"+name+".1"] = "older"
	check(t, m, 0, "archive "+name+"\narchived=1 deleted=0 kept=0 ignored=0\n", "d")
	for p, want := range map[string]string{name: "old", name + ".1": "older", name + ".2": name} {
		if got := m.files["d/archive/"+p]; got != want {
			t.Errorf("%s = %q, want %q", p, got, want)
		}
	}
}

func TestDryRunChangesNothing(t *testing.T) {
	m := newFS(".log 1 archive\n.tmp 1 delete", "b-2026-01-01.tmp", "a-2026-01-01.log")
	files, dirs := maps.Clone(m.files), maps.Clone(m.dirs)
	want := "archive a-2026-01-01.log\ndelete b-2026-01-01.tmp\narchived=1 deleted=1 kept=0 ignored=0\n"
	check(t, m, 0, want, "--dry-run", "d")
	if !maps.Equal(files, m.files) || !maps.Equal(dirs, m.dirs) {
		t.Fatalf("dry run changed the file system: %v %v", m.files, m.dirs)
	}
	check(t, m, 0, want, "d")
}

func TestLog(t *testing.T) {
	m := newFS(".log 1 delete", "a-2026-01-01.log")
	m.files["d/sweep.log"] = "earlier\n"
	check(t, m, 0, "delete a-2026-01-01.log\narchived=0 deleted=1 kept=0 ignored=0\n", "d")
	want := "earlier\n1773187140 delete a-2026-01-01.log\n"
	if got := m.files["d/sweep.log"]; got != want {
		t.Fatalf("log = %q, want %q", got, want)
	}
}

func TestMatching(t *testing.T) {
	rules, err := parseRules(".gz 1 delete\n.tar.gz 2 archive\n.gz 3 archive")
	if err != nil {
		t.Fatal(err)
	}
	for name, wantDays := range map[string]int{
		"a-2026-01-01.gz":            1,
		"a-2026-01-01.tar.gz":        2,
		"a-b-2024-02-29.gz":          1,
		"a-2025-01-01-2026-01-01.gz": 1,
		"a-2026-02-30.gz":            -1,
		"a-2025-02-29.gz":            -1,
		"-2026-01-01.gz":             -1,
		"2026-01-01.gz":              -1,
		"a_2026-01-01.gz":            -1,
		"a-2026-1-01.gz":             -1,
		"a-2026-01-01.GZ":            -1,
		"a-2026-01-01.gz.1":          -1,
		"a-2026-01-01.old.gz":        -1,
		"a-2026-01-01":               -1,
	} {
		r, _, ok := match(rules, name)
		if ok != (wantDays >= 0) || ok && r.days != wantDays {
			t.Errorf("match(%q) = %+v, %v; want days %d", name, r, ok, wantDays)
		}
	}
}

func TestVeryOldDate(t *testing.T) {
	m := newFS(".log 36500 delete", "a-0001-01-01.log")
	check(t, m, 0, "delete a-0001-01-01.log\narchived=0 deleted=1 kept=0 ignored=0\n", "d")
}

func TestValidRules(t *testing.T) {
	rules, err := parseRules("# c\n\n   \n.a   0   delete\n.b 36500 archive\n.c 007 delete\n")
	if err != nil || len(rules) != 3 || rules[2].days != 7 {
		t.Fatalf("rules %+v, err %v", rules, err)
	}
}

func TestInvalidRuleChangesNothing(t *testing.T) {
	for _, bad := range []string{
		"log 1 delete", ". 1 delete", ".log -1 delete", ".log +1 delete", ".log 36501 delete",
		".log 99999999999999999999 delete", ".log 1.5 delete", ".log 1 remove", ".log 1",
		".log 1 delete x", ".log\t1\tdelete", " # indented",
	} {
		m := newFS("# c\n.log 1 delete\n"+bad+"\nalso bad\n", "a-2026-01-01.log")
		files := maps.Clone(m.files)
		status, out, errOut := runTest(m, "d")
		if status != 2 || out != "" || !strings.HasPrefix(errOut, "retention.conf:3: ") {
			t.Errorf("%q: status %d, stdout %q, stderr %q", bad, status, out, errOut)
		}
		if !maps.Equal(files, m.files) {
			t.Errorf("%q: files changed", bad)
		}
	}
}

func TestExitStatuses(t *testing.T) {
	noConf := newFS("")
	delete(noConf.files, "d/retention.conf")
	check(t, noConf, 3, "", "d")
	check(t, newFS(""), 3, "", "nope")
	check(t, newFS(""), 3, "", "")
	for _, args := range [][]string{{}, {"--dry-run"}, {"d", "--dry-run"}, {"d", "e"}, {"-x"}} {
		check(t, newFS(""), 64, "", args...)
	}
	broken := newFS(".log 1 delete", "a-2026-01-01.log")
	broken.removeErr = errors.New("disk on fire")
	check(t, broken, 1, "", "d")
}
