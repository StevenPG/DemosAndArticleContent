package main

import (
	"cmp"
	"math"
	"slices"
	"strings"
)

const (
	errParse    = "#PARSE"
	errCycle    = "#CYCLE"
	errRef      = "#REF"
	errDiv0     = "#DIV0"
	errOverflow = "#OVERFLOW"
)

// result is an integer value, or an error if err is not empty.
type result struct {
	value int64
	err   string
}

type cell struct {
	name       string
	code       []instr
	result     result
	waiting    int     // references to defined cells not yet evaluated
	dependents []*cell // one entry per reference to this cell
}

// evaluate computes every cell and returns them in output order.
//
// Cells are evaluated in dependency order without recursion. A cell that never
// becomes ready is one from which a cycle is reachable.
func evaluate(defs map[string]string) []*cell {
	cells := make(map[string]*cell, len(defs))
	for name, expr := range defs {
		c := &cell{name: name, result: result{err: errCycle}}
		code, ok := compile(expr)
		if ok {
			c.code = code
		}
		cells[name] = c
	}

	var ready []*cell
	for _, c := range cells {
		for _, in := range c.code {
			if in.op != opRef {
				continue
			}
			if dep, ok := cells[in.ref]; ok {
				c.waiting++
				dep.dependents = append(dep.dependents, c)
			}
		}
		if c.waiting == 0 {
			ready = append(ready, c)
		}
	}

	for len(ready) > 0 {
		c := ready[len(ready)-1]
		ready = ready[:len(ready)-1]
		c.result = evalCode(c.code, cells)
		for _, d := range c.dependents {
			if d.waiting--; d.waiting == 0 {
				ready = append(ready, d)
			}
		}
	}

	sorted := make([]*cell, 0, len(cells))
	for _, c := range cells {
		sorted = append(sorted, c)
	}
	slices.SortFunc(sorted, func(a, b *cell) int { return compareNames(a.name, b.name) })
	return sorted
}

// compareNames orders by column (length, then alphabetically) and then by row.
func compareNames(a, b string) int {
	split := func(s string) (string, string) {
		i := strings.IndexAny(s, "0123456789")
		return s[:i], s[i:]
	}
	ac, ar := split(a)
	bc, br := split(b)
	// Rows have no leading zeros, so a longer row is a larger number.
	return cmp.Or(
		cmp.Compare(len(ac), len(bc)), strings.Compare(ac, bc),
		cmp.Compare(len(ar), len(br)), strings.Compare(ar, br))
}

// evalCode evaluates the postfix code of one cell whose references are all
// resolved. Empty code means the expression did not parse.
func evalCode(code []instr, cells map[string]*cell) result {
	if len(code) == 0 {
		return result{err: errParse}
	}
	var stack []int64
	for _, in := range code {
		var v int64
		var err string
		argc := 0
		switch in.op {
		case opNumber:
			v = in.value
		case opRef:
			if dep, ok := cells[in.ref]; ok {
				v, err = dep.result.value, dep.result.err
			} else {
				err = errRef
			}
		case opNeg:
			argc = 1
			v, err = subtract(0, stack[len(stack)-1])
		case opAdd, opSub, opMul, opDiv:
			argc = 2
			v, err = binary(in.op, stack[len(stack)-2], stack[len(stack)-1])
		case opSum, opMin, opMax:
			argc = in.argc
			args := stack[len(stack)-argc:]
			switch in.op {
			case opMin:
				v = slices.Min(args)
			case opMax:
				v = slices.Max(args)
			case opSum:
				for _, a := range args {
					if v, err = binary(opAdd, v, a); err != "" {
						break
					}
				}
			}
		}
		if err != "" {
			return result{err: err}
		}
		stack = append(stack[:len(stack)-argc], v)
	}
	return result{value: stack[0]}
}

func subtract(a, b int64) (int64, string) {
	r := a - b
	if (b > 0 && r > a) || (b < 0 && r < a) {
		return 0, errOverflow
	}
	return r, ""
}

func binary(op opcode, a, b int64) (int64, string) {
	switch op {
	case opAdd:
		r := a + b
		if (b > 0 && r < a) || (b < 0 && r > a) {
			return 0, errOverflow
		}
		return r, ""
	case opSub:
		return subtract(a, b)
	case opMul:
		r := a * b
		if a != 0 && (r/a != b || (a == -1 && b == math.MinInt64)) {
			return 0, errOverflow
		}
		return r, ""
	default: // opDiv
		if b == 0 {
			return 0, errDiv0
		}
		if a == math.MinInt64 && b == -1 {
			return 0, errOverflow
		}
		return a / b, ""
	}
}
