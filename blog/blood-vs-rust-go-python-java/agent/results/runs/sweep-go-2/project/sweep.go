package main

import (
	"errors"
	"fmt"
	"io"
	"io/fs"
	"slices"
	"strconv"
	"strings"
	"syscall"
	"time"
)

const (
	exitOK       = 0
	exitIO       = 1
	exitBadRule  = 2
	exitNotFound = 3
	exitUsage    = 64

	configName = "retention.conf"
	logName    = "sweep.log"
	maxDays    = 36500
)

// FileSystem is everything the retention logic may do to storage.
type FileSystem interface {
	// IsDir reports whether path is a directory.
	IsDir(path string) (bool, error)
	ReadFile(path string) ([]byte, error)
	// ReadDir lists the direct children of a directory.
	ReadDir(path string) ([]Entry, error)
	MkdirAll(path string) error
	// Move renames a file. It fails with fs.ErrExist rather than overwrite.
	Move(from, to string) error
	Remove(path string) error
	// Append adds data to a file, creating it if needed.
	Append(path string, data []byte) error
}

// Entry is one child of a directory. Symlinks are not regular.
type Entry struct {
	Name    string
	Regular bool
}

type rule struct {
	suffix string
	days   int
	action string // "archive" or "delete"
}

// run executes the program and returns its exit status.
func run(args []string, fsys FileSystem, now func() time.Time, stdout, stderr io.Writer) int {
	dryRun := len(args) > 0 && args[0] == "--dry-run"
	if dryRun {
		args = args[1:]
	}
	if len(args) != 1 || strings.HasPrefix(args[0], "-") {
		fmt.Fprintln(stderr, "usage: sweep [--dry-run] DIR")
		return exitUsage
	}
	dir := args[0]

	fail := func(status int, err error) int {
		fmt.Fprintln(stderr, "sweep:", err)
		return status
	}
	notFoundOr := func(err error) int {
		if errors.Is(err, fs.ErrNotExist) || errors.Is(err, syscall.ENOTDIR) {
			return fail(exitNotFound, err)
		}
		return fail(exitIO, err)
	}

	// An empty DIR must not turn into paths under "/".
	if dir == "" {
		return fail(exitNotFound, errors.New("directory does not exist"))
	}
	isDir, err := fsys.IsDir(dir)
	if err != nil {
		return notFoundOr(err)
	}
	if !isDir {
		return fail(exitNotFound, fmt.Errorf("%s: not a directory", dir))
	}
	// Plain concatenation: path cleaning would change the meaning of "link/..".
	prefix := strings.TrimRight(dir, "/") + "/"

	config, err := fsys.ReadFile(prefix + configName)
	if err != nil {
		return notFoundOr(err)
	}
	rules, line, err := parseRules(string(config))
	if err != nil {
		fmt.Fprintf(stderr, "%s:%d: %v\n", configName, line, err)
		return exitBadRule
	}

	entries, err := fsys.ReadDir(dir)
	if err != nil {
		return fail(exitIO, err)
	}
	var names []string
	for _, e := range entries {
		if e.Regular && e.Name != configName && e.Name != logName {
			names = append(names, e.Name)
		}
	}
	slices.Sort(names)

	today := dayNumber(now())
	var archived, deleted, kept, ignored int
	for _, name := range names {
		date, r, ok := match(name, rules)
		if !ok {
			ignored++
			continue
		}
		if today-dayNumber(date) <= int64(r.days) {
			kept++
			continue
		}
		if !dryRun {
			if err := apply(fsys, prefix, name, r.action); err != nil {
				return fail(exitIO, err)
			}
			entry := fmt.Sprintf("%d %s %s\n", now().Unix(), r.action, name)
			if err := fsys.Append(prefix+logName, []byte(entry)); err != nil {
				// The action did happen, so still report it.
				fmt.Fprintln(stdout, r.action, name)
				return fail(exitIO, err)
			}
		}
		if _, err := fmt.Fprintln(stdout, r.action, name); err != nil {
			return fail(exitIO, err)
		}
		if r.action == "archive" {
			archived++
		} else {
			deleted++
		}
	}
	if _, err := fmt.Fprintf(stdout, "archived=%d deleted=%d kept=%d ignored=%d\n",
		archived, deleted, kept, ignored); err != nil {
		return fail(exitIO, err)
	}
	return exitOK
}

// apply deletes or archives the named file in the directory given by prefix.
func apply(fsys FileSystem, prefix, name, action string) error {
	if action == "delete" {
		return fsys.Remove(prefix + name)
	}
	archive := prefix + "archive"
	if err := fsys.MkdirAll(archive); err != nil {
		return err
	}
	target := archive + "/" + name
	for n := 1; ; n++ {
		err := fsys.Move(prefix+name, target)
		if !errors.Is(err, fs.ErrExist) {
			return err
		}
		target = archive + "/" + name + "." + strconv.Itoa(n)
	}
}

// parseRules reads the configuration. On failure it also returns the 1-based
// number of the first invalid line.
func parseRules(config string) ([]rule, int, error) {
	var rules []rule
	for i, line := range strings.Split(config, "\n") {
		if strings.TrimSpace(line) == "" || strings.HasPrefix(line, "#") {
			continue
		}
		r, err := parseRule(line)
		if err != nil {
			return nil, i + 1, err
		}
		rules = append(rules, r)
	}
	return rules, 0, nil
}

func parseRule(line string) (rule, error) {
	fields := strings.FieldsFunc(line, func(c rune) bool { return c == ' ' })
	if len(fields) != 3 {
		return rule{}, fmt.Errorf("expected SUFFIX DAYS ACTION, got %d fields", len(fields))
	}
	suffix, daysText, action := fields[0], fields[1], fields[2]
	if len(suffix) < 2 || suffix[0] != '.' {
		return rule{}, fmt.Errorf("invalid suffix %q", suffix)
	}
	// ParseUint accepts decimal digits only: no sign, spaces or underscores.
	days, err := strconv.ParseUint(daysText, 10, 32)
	if err != nil || days > maxDays {
		return rule{}, fmt.Errorf("invalid days %q", daysText)
	}
	if action != "archive" && action != "delete" {
		return rule{}, fmt.Errorf("invalid action %q", action)
	}
	return rule{suffix, int(days), action}, nil
}

// match returns the file's date and the first rule that applies to it.
func match(name string, rules []rule) (time.Time, rule, bool) {
	const dateLen = len("-YYYY-MM-DD")
	for _, r := range rules {
		head, ok := strings.CutSuffix(name, r.suffix)
		// The stem needs at least one byte before the date.
		if !ok || len(head) <= dateLen || head[len(head)-dateLen] != '-' {
			continue
		}
		date, err := time.Parse(time.DateOnly, head[len(head)-dateLen+1:])
		if err == nil {
			return date, r, true
		}
	}
	return time.Time{}, rule{}, false
}

// dayNumber counts UTC calendar days since the Unix epoch. It avoids
// time.Duration, which overflows after about 292 years.
func dayNumber(t time.Time) int64 {
	const day = 24 * 60 * 60
	s := t.Unix()
	n := s / day
	if s%day < 0 {
		n--
	}
	return n
}
