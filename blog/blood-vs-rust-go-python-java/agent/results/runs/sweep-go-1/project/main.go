// Command sweep applies a retention policy to the dated files in a directory.
package main

import (
	"io"
	"os"
	"os/signal"
	"syscall"
	"time"
)

func main() {
	// Report a closed pipe as a write error (status 1) rather than dying on the signal.
	signal.Ignore(syscall.SIGPIPE)
	os.Exit(run(os.Args[1:], osFS{}, time.Now, os.Stdout, os.Stderr))
}

// run is the whole program with its dependencies injected. It returns the exit status.
func run(args []string, fsys FileSystem, now Clock, stdout, stderr io.Writer) int {
	dryRun := len(args) > 0 && args[0] == "--dry-run"
	if dryRun {
		args = args[1:]
	}
	if len(args) != 1 || (len(args[0]) > 0 && args[0][0] == '-') {
		io.WriteString(stderr, "usage: sweep [--dry-run] DIR\n")
		return exitUsage
	}
	return sweep(fsys, now, args[0], dryRun, stdout, stderr)
}
