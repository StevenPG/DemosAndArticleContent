// Command sweep applies a retention policy to dated files in a directory.
package main

import (
	"os"
	"os/signal"
	"syscall"
	"time"
)

func main() {
	// Report a closed pipe as a write error (status 1) instead of being killed.
	signal.Ignore(syscall.SIGPIPE)
	os.Exit(run(os.Args[1:], osFS{}, time.Now, os.Stdout, os.Stderr))
}
