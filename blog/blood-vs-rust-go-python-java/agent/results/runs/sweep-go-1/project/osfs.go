package main

import (
	"errors"
	"io/fs"
	"os"
)

// osFS is the FileSystem backed by the real disk.
type osFS struct{}

func (osFS) IsDir(path string) (bool, error) {
	info, err := os.Stat(path)
	if err != nil {
		return false, err
	}
	return info.IsDir(), nil
}

func (osFS) ReadFile(path string) ([]byte, error) { return os.ReadFile(path) }

func (osFS) RegularFiles(dir string) ([]string, error) {
	entries, err := os.ReadDir(dir)
	if err != nil {
		return nil, err
	}
	var names []string
	for _, e := range entries {
		if e.Type().IsRegular() {
			names = append(names, e.Name())
		}
	}
	return names, nil
}

func (osFS) Remove(path string) error { return os.Remove(path) }

func (f osFS) Mkdir(path string) error {
	err := os.Mkdir(path, 0o777)
	if errors.Is(err, fs.ErrExist) {
		if isDir, statErr := f.IsDir(path); statErr == nil && isDir {
			return nil
		}
		// Not wrapped: callers must not mistake this for a taken file name.
		return errors.New("sweep: " + path + " is not a directory")
	}
	return err
}

// Move hard-links and then unlinks, because link never replaces an existing
// name whereas rename silently does.
func (osFS) Move(from, to string) error {
	err := os.Link(from, to)
	if err == nil {
		if err := os.Remove(from); err != nil {
			os.Remove(to) // best effort: do not leave the file in both places
			return err
		}
		return nil
	}
	if errors.Is(err, fs.ErrExist) {
		return err
	}
	// Some file systems and ownership rules forbid hard links.
	if _, statErr := os.Lstat(to); statErr == nil {
		return fs.ErrExist
	} else if !errors.Is(statErr, fs.ErrNotExist) {
		return statErr
	}
	return os.Rename(from, to)
}

func (osFS) Append(path string, data []byte) error {
	f, err := os.OpenFile(path, os.O_WRONLY|os.O_APPEND|os.O_CREATE, 0o666)
	if err != nil {
		return err
	}
	_, err = f.Write(data)
	return errors.Join(err, f.Close())
}
