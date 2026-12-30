package main

import (
	"bytes"
	"slices"
)

// record holds the required fields of a valid line. path points into the line
// it was parsed from and is only valid as long as that buffer is.
type record struct {
	path   []byte
	status int
	dur    int64
}

// parser parses lines, reusing its scratch space between calls.
type parser struct {
	keys [][]byte // keys of the current line, as slices of it
}

// parse parses one line, without its trailing newline. It reports false for a
// bad line.
func (p *parser) parse(line []byte) (record, bool) {
	var rec record
	var hasPath, hasStatus, hasDur bool
	p.keys = p.keys[:0]

	for rest := line; ; {
		n := 0
		for n < len(rest) && isKeyByte(rest[n]) {
			n++
		}
		if n == 0 || n == len(rest) || rest[n] != '=' {
			return record{}, false
		}
		key := rest[:n]
		rest = rest[n+1:]

		var value []byte
		if len(rest) > 0 && rest[0] == '"' {
			end := bytes.IndexByte(rest[1:], '"')
			if end < 0 {
				return record{}, false
			}
			value, rest = rest[1:1+end], rest[end+2:]
		} else {
			end := 0
			for end < len(rest) && rest[end] != ' ' {
				if rest[end] == '"' || rest[end] == '=' {
					return record{}, false
				}
				end++
			}
			value, rest = rest[:end], rest[end:]
		}

		p.keys = append(p.keys, key)
		ok := true
		switch string(key) {
		case "path":
			rec.path, hasPath = value, true
			ok = len(value) > 0
		case "status":
			var v int64
			v, ok = parseDigits(value, 3)
			ok = ok && len(value) == 3 && v >= 100 && v <= 599
			rec.status, hasStatus = int(v), true
		case "dur":
			rec.dur, ok = parseDigits(value, 18)
			hasDur = true
		}
		if !ok {
			return record{}, false
		}

		if len(rest) == 0 {
			break
		}
		if rest[0] != ' ' {
			return record{}, false
		}
		rest = rest[1:]
	}

	if !hasPath || !hasStatus || !hasDur || hasDuplicate(p.keys) {
		return record{}, false
	}
	return rec, true
}

func isKeyByte(c byte) bool {
	return 'a' <= c && c <= 'z' || '0' <= c && c <= '9' || c == '_'
}

// parseDigits parses 1 to maxLen decimal digits; maxLen must be at most 18.
func parseDigits(b []byte, maxLen int) (int64, bool) {
	if len(b) == 0 || len(b) > maxLen {
		return 0, false
	}
	var v int64
	for _, c := range b {
		if c < '0' || c > '9' {
			return 0, false
		}
		v = v*10 + int64(c-'0')
	}
	return v, true
}

// hasDuplicate reports whether a key occurs twice. It may reorder keys. Long
// lists are sorted so that a line with very many keys does not take quadratic
// time.
func hasDuplicate(keys [][]byte) bool {
	if len(keys) <= 16 {
		for i, k := range keys {
			for _, other := range keys[:i] {
				if bytes.Equal(k, other) {
					return true
				}
			}
		}
		return false
	}
	slices.SortFunc(keys, bytes.Compare)
	for i := 1; i < len(keys); i++ {
		if bytes.Equal(keys[i-1], keys[i]) {
			return true
		}
	}
	return false
}
