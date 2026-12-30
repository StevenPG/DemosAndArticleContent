package main

import (
	"errors"
	"fmt"
	"strings"
	"time"
)

const maxDays = 36500

type action string

const (
	actionArchive action = "archive"
	actionDelete  action = "delete"
)

type rule struct {
	suffix string
	days   int
	action action
}

// parseRules parses the contents of retention.conf. The error names the first invalid line.
func parseRules(conf string) ([]rule, error) {
	var rules []rule
	for i, line := range strings.Split(conf, "\n") {
		if strings.TrimSpace(line) == "" || strings.HasPrefix(line, "#") {
			continue
		}
		r, err := parseRule(line)
		if err != nil {
			return nil, fmt.Errorf("%s:%d: %w", confName, i+1, err)
		}
		rules = append(rules, r)
	}
	return rules, nil
}

func parseRule(line string) (rule, error) {
	// Only spaces separate fields; tabs and other whitespace do not.
	fields := strings.FieldsFunc(line, func(c rune) bool { return c == ' ' })
	if len(fields) != 3 {
		return rule{}, errors.New("expected three fields: SUFFIX DAYS ACTION")
	}
	suffix := fields[0]
	if len(suffix) < 2 || suffix[0] != '.' {
		return rule{}, errors.New("SUFFIX must be '.' followed by at least one character")
	}
	days, ok := parseDays(fields[1])
	if !ok {
		return rule{}, fmt.Errorf("DAYS must be a whole number from 0 to %d", maxDays)
	}
	act := action(fields[2])
	if act != actionArchive && act != actionDelete {
		return rule{}, errors.New("ACTION must be archive or delete")
	}
	return rule{suffix, days, act}, nil
}

func parseDays(s string) (int, bool) {
	n := 0
	for _, c := range []byte(s) {
		if c < '0' || c > '9' {
			return 0, false
		}
		n = n*10 + int(c-'0')
		if n > maxDays { // checked every digit, so n cannot overflow
			return 0, false
		}
	}
	return n, s != ""
}

// match returns the first rule under which name is a dated file, along with its date.
func match(rules []rule, name string) (rule, time.Time, bool) {
	const dateLen = len("-2006-01-02")
	for _, r := range rules {
		head, ok := strings.CutSuffix(name, r.suffix)
		if !ok || len(head) <= dateLen { // STEM needs at least one byte
			continue
		}
		tail := head[len(head)-dateLen:]
		if tail[0] != '-' {
			continue
		}
		// Parse rejects anything that is not a real calendar date.
		date, err := time.Parse(time.DateOnly, tail[1:])
		if err == nil {
			return r, date, true
		}
	}
	return rule{}, time.Time{}, false
}
