package main

import (
	"bytes"
	"slices"
)

// record holds the fields of one valid line. path is a view into the line
// given to the parser and is only valid as long as that buffer is.
type record struct {
	path   []byte
	status int
	dur    int64
}

// parser carries scratch space which is reused from line to line.
type parser struct {
	keys [][]byte
}

// parse parses one non-empty line, without its trailing newline. It reports
// false if the line breaks any rule of the format.
func (p *parser) parse(line []byte) (record, bool) {
	var rec record
	var hasPath, hasStatus, hasDur bool
	p.keys = p.keys[:0]

	for i := 0; ; i++ { // i++ steps over the space between pairs
		start := i
		for i < len(line) && isKeyByte(line[i]) {
			i++
		}
		if i == start || i == len(line) || line[i] != '=' {
			return record{}, false
		}
		key := line[start:i]
		i++ // '='

		var value []byte
		if i < len(line) && line[i] == '"' {
			i++
			n := bytes.IndexByte(line[i:], '"')
			if n < 0 {
				return record{}, false
			}
			value = line[i : i+n]
			i += n + 1
		} else {
			start = i
			for i < len(line) && line[i] != ' ' && line[i] != '"' && line[i] != '=' {
				i++
			}
			value = line[start:i]
		}
		if i < len(line) && line[i] != ' ' {
			return record{}, false
		}

		p.keys = append(p.keys, key)
		ok := true
		switch string(key) {
		case "path":
			rec.path, hasPath = value, true
			ok = len(value) > 0
		case "status":
			var n int64
			n, ok = parseDigits(value)
			ok = ok && len(value) == 3 && n >= 100 && n <= 599
			rec.status, hasStatus = int(n), true
		case "dur":
			rec.dur, ok = parseDigits(value)
			hasDur = true
		}
		if !ok {
			return record{}, false
		}
		if i == len(line) {
			break
		}
	}

	if !hasPath || !hasStatus || !hasDur {
		return record{}, false
	}
	// Sorting finds duplicates without copying keys, and stays fast even for
	// a line with a huge number of them.
	slices.SortFunc(p.keys, bytes.Compare)
	for i := 1; i < len(p.keys); i++ {
		if bytes.Equal(p.keys[i-1], p.keys[i]) {
			return record{}, false
		}
	}
	return rec, true
}

func isKeyByte(c byte) bool {
	return c >= 'a' && c <= 'z' || c >= '0' && c <= '9' || c == '_'
}

// parseDigits parses 1 to 18 decimal digits, which always fit in an int64.
func parseDigits(b []byte) (int64, bool) {
	if len(b) < 1 || len(b) > 18 {
		return 0, false
	}
	var n int64
	for _, c := range b {
		if c < '0' || c > '9' {
			return 0, false
		}
		n = n*10 + int64(c-'0')
	}
	return n, true
}
