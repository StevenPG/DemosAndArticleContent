package main

import (
	"math"
	"strconv"
)

type cellError string

const (
	errSyntax   cellError = "#PARSE"
	errCycle    cellError = "#CYCLE"
	errRef      cellError = "#REF"
	errDiv0     cellError = "#DIV0"
	errOverflow cellError = "#OVERFLOW"
)

// result is a number, or an error if err is not empty.
type result struct {
	number int64
	err    cellError
}

func (r result) String() string {
	if r.err != "" {
		return string(r.err)
	}
	return strconv.FormatInt(r.number, 10)
}

// evaluate computes every cell in dependency order, without recursion, so
// that reference chains of any length work. Cells that never become ready
// are exactly those that can reach a cycle.
func evaluate(cells map[string]string) map[string]result {
	results := make(map[string]result, len(cells))
	code := make(map[string][]instruction, len(cells))
	pending := make(map[string]int)         // unevaluated references per cell
	dependents := make(map[string][]string) // reverse reference edges
	var ready []string

	for name, expr := range cells {
		compiled, err := compile(expr)
		if err != nil {
			results[name] = result{err: errSyntax}
		}
		code[name] = compiled
		for _, in := range compiled {
			if in.op != opRef {
				continue
			}
			if _, defined := cells[in.ref]; defined {
				pending[name]++
				dependents[in.ref] = append(dependents[in.ref], name)
			}
		}
		if pending[name] == 0 {
			ready = append(ready, name)
		}
	}

	for len(ready) > 0 {
		name := ready[len(ready)-1]
		ready = ready[:len(ready)-1]
		if _, unparsed := results[name]; !unparsed {
			results[name] = execute(code[name], results)
		}
		for _, dependent := range dependents[name] {
			pending[dependent]--
			if pending[dependent] == 0 {
				ready = append(ready, dependent)
			}
		}
	}

	for name := range cells {
		if pending[name] > 0 {
			results[name] = result{err: errCycle}
		}
	}
	return results
}

// execute runs postfix code. Instructions are in left-to-right evaluation
// order, so the first error met is the result. Every defined cell that the
// code references must already be in results.
func execute(code []instruction, results map[string]result) result {
	var stack []int64
	for _, in := range code {
		switch in.op {
		case opNumber:
			stack = append(stack, in.number)
		case opRef:
			r, defined := results[in.ref]
			if !defined {
				return result{err: errRef}
			}
			if r.err != "" {
				return r
			}
			stack = append(stack, r.number)
		case opNeg:
			top := len(stack) - 1
			if stack[top] == math.MinInt64 {
				return result{err: errOverflow}
			}
			stack[top] = -stack[top]
		default:
			top := len(stack) - 1
			n, err := apply(in.op, stack[top-1], stack[top])
			if err != "" {
				return result{err: err}
			}
			stack = stack[:top]
			stack[top-1] = n
		}
	}
	return result{number: stack[0]}
}

// apply performs a checked binary operation.
func apply(op opcode, a, b int64) (int64, cellError) {
	switch op {
	case opAdd:
		c := a + b
		if (b > 0 && c < a) || (b < 0 && c > a) {
			return 0, errOverflow
		}
		return c, ""
	case opSub:
		c := a - b
		if (b > 0 && c > a) || (b < 0 && c < a) {
			return 0, errOverflow
		}
		return c, ""
	case opMul:
		c := a * b
		if a != 0 && (c/a != b || (a == -1 && b == math.MinInt64)) {
			return 0, errOverflow
		}
		return c, ""
	case opDiv:
		if b == 0 {
			return 0, errDiv0
		}
		if a == math.MinInt64 && b == -1 {
			return 0, errOverflow
		}
		return a / b, ""
	case opMin:
		return min(a, b), ""
	case opMax:
		return max(a, b), ""
	}
	panic("unknown opcode")
}
