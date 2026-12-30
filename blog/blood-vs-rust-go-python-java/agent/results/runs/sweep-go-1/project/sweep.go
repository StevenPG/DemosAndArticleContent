package main

import (
	"errors"
	"fmt"
	"io"
	"io/fs"
	"slices"
	"strconv"
	"syscall"
	"time"
)

const (
	exitOK      = 0
	exitIO      = 1
	exitConfig  = 2
	exitMissing = 3
	exitUsage   = 64
)

const (
	confName    = "retention.conf"
	logName     = "sweep.log"
	archiveName = "archive"
)

// Clock returns the current time.
type Clock func() time.Time

// FileSystem is everything the retention logic may do to storage.
// Errors match fs.ErrNotExist and fs.ErrExist where those apply.
type FileSystem interface {
	// IsDir reports whether path (following symlinks) is a directory.
	IsDir(path string) (bool, error)
	ReadFile(path string) ([]byte, error)
	// RegularFiles lists the names of the regular files directly inside dir.
	RegularFiles(dir string) ([]string, error)
	Remove(path string) error
	// Mkdir creates a directory; it succeeds if the directory already exists.
	Mkdir(path string) error
	// Move renames a file, failing with fs.ErrExist rather than replacing anything.
	Move(from, to string) error
	// Append adds data to the end of a file, creating it if needed.
	Append(path string, data []byte) error
}

// sweep applies the policy in dir and returns the exit status.
func sweep(fsys FileSystem, now Clock, dir string, dryRun bool, stdout, stderr io.Writer) int {
	fail := func(status int, err error) int {
		fmt.Fprintln(stderr, err)
		return status
	}

	// An empty dir would otherwise turn into paths under the root directory.
	isDir := false
	if dir != "" {
		var err error
		isDir, err = fsys.IsDir(dir)
		if err != nil && !missing(err) {
			return fail(exitIO, err)
		}
	}
	if !isDir {
		return fail(exitMissing, fmt.Errorf("sweep: no such directory: %q", dir))
	}

	conf, err := fsys.ReadFile(join(dir, confName))
	if err != nil {
		if missing(err) {
			return fail(exitMissing, err)
		}
		return fail(exitIO, err)
	}
	rules, err := parseRules(string(conf))
	if err != nil {
		return fail(exitConfig, err)
	}

	names, err := fsys.RegularFiles(dir)
	if err != nil {
		return fail(exitIO, err)
	}
	slices.Sort(names) // byte order

	today := now().UTC().Truncate(24 * time.Hour)
	var archived, deleted, kept, ignored int
	for _, name := range names {
		if name == confName || name == logName {
			continue
		}
		r, date, ok := match(rules, name)
		if !ok {
			ignored++
			continue
		}
		// Unix seconds, because time.Duration cannot span more than 292 years.
		age := (today.Unix() - date.Unix()) / (24 * 60 * 60)
		if age <= int64(r.days) {
			kept++
			continue
		}

		if err := apply(fsys, dir, name, r.action, dryRun); err != nil {
			return fail(exitIO, err)
		}
		if r.action == actionArchive {
			archived++
		} else {
			deleted++
		}
		// Log before printing, so a broken stdout cannot leave an action unlogged.
		if !dryRun {
			entry := fmt.Sprintf("%d %s %s\n", now().Unix(), r.action, name)
			if err := fsys.Append(join(dir, logName), []byte(entry)); err != nil {
				return fail(exitIO, err)
			}
		}
		if _, err := fmt.Fprintf(stdout, "%s %s\n", r.action, name); err != nil {
			return fail(exitIO, err)
		}
	}

	if _, err := fmt.Fprintf(stdout, "archived=%d deleted=%d kept=%d ignored=%d\n",
		archived, deleted, kept, ignored); err != nil {
		return fail(exitIO, err)
	}
	return exitOK
}

// apply carries out one action. A dry run only checks that the archive is usable.
func apply(fsys FileSystem, dir, name string, act action, dryRun bool) error {
	path := join(dir, name)
	if act == actionDelete {
		if dryRun {
			return nil
		}
		return fsys.Remove(path)
	}

	archive := join(dir, archiveName)
	if dryRun {
		isDir, err := fsys.IsDir(archive)
		if errors.Is(err, fs.ErrNotExist) {
			return nil
		}
		if err == nil && !isDir {
			err = fmt.Errorf("sweep: %s is not a directory", archive)
		}
		return err
	}
	if err := fsys.Mkdir(archive); err != nil {
		return err
	}
	base := join(archive, name)
	target := base
	for n := 1; ; n++ {
		err := fsys.Move(path, target)
		if !errors.Is(err, fs.ErrExist) {
			return err
		}
		target = base + "." + strconv.Itoa(n)
	}
}

// join does not clean the path: "link/.." must mean what the OS says it means.
func join(dir, name string) string { return dir + "/" + name }

func missing(err error) bool {
	return errors.Is(err, fs.ErrNotExist) || errors.Is(err, syscall.ENOTDIR)
}
