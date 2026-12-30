package main

import (
	"fmt"
	"strconv"
	"strings"
)

const blanks = " \t"

// readSheet returns the expression text of every defined cell. The last
// definition of a cell wins. Expressions are not validated here.
func readSheet(text string) (map[string]string, error) {
	defs := make(map[string]string)
	for i, line := range strings.Split(text, "\n") {
		trimmed := strings.Trim(line, blanks)
		if trimmed == "" || trimmed[0] == '#' {
			continue
		}
		name, expr, found := strings.Cut(trimmed, "=")
		name = strings.Trim(name, blanks)
		if !found || !isCellName(name) {
			return nil, fmt.Errorf("line %d: invalid cell definition", i+1)
		}
		defs[name] = expr
	}
	return defs, nil
}

func isUpper(c byte) bool { return c >= 'A' && c <= 'Z' }
func isDigit(c byte) bool { return c >= '0' && c <= '9' }

// span returns the index of the first byte at or after i that fails ok.
func span(s string, i int, ok func(byte) bool) int {
	for i < len(s) && ok(s[i]) {
		i++
	}
	return i
}

// isCellName reports whether s is 1-3 letters followed by a 1-6 digit row
// number without a leading zero.
func isCellName(s string) bool {
	letters := span(s, 0, isUpper)
	digits := len(s) - letters
	return letters >= 1 && letters <= 3 &&
		digits >= 1 && digits <= 6 && s[letters] != '0' &&
		span(s, letters, isDigit) == len(s)
}

type opcode byte

const (
	opNumber opcode = iota
	opRef
	opNeg
	opAdd
	opSub
	opMul
	opDiv
	opSum
	opMin
	opMax
	opParen // only used on the operator stack while compiling
)

// instr is one step of an expression in postfix order.
type instr struct {
	op    opcode
	argc  int    // opSum, opMin, opMax
	value int64  // opNumber
	ref   string // opRef
}

var functions = map[string]opcode{"SUM": opSum, "MIN": opMin, "MAX": opMax}

func precedence(op opcode) int {
	switch op {
	case opAdd, opSub:
		return 1
	case opMul, opDiv:
		return 2
	case opNeg:
		return 3
	}
	return 0 // parentheses and function calls
}

var binaryOps = map[byte]opcode{'+': opAdd, '-': opSub, '*': opMul, '/': opDiv}

// compile turns an expression into postfix code. It reports false if the
// expression is invalid. It does not recurse, so nesting depth is unlimited.
func compile(s string) ([]instr, bool) {
	var code, pending []instr // output and operator stack
	wantOperand := true

	// reduce emits pending operators that bind at least as tightly as min.
	reduce := func(min int) {
		for len(pending) > 0 && precedence(pending[len(pending)-1].op) >= min {
			code = append(code, pending[len(pending)-1])
			pending = pending[:len(pending)-1]
		}
	}

	for i := 0; ; {
		i = span(s, i, func(c byte) bool { return c == ' ' || c == '\t' })
		if i == len(s) {
			break
		}
		c := s[i]
		switch {
		case wantOperand && isDigit(c):
			end := span(s, i, isDigit)
			v, err := strconv.ParseInt(s[i:end], 10, 64)
			if err != nil {
				return nil, false
			}
			code = append(code, instr{op: opNumber, value: v})
			i, wantOperand = end, false
		case wantOperand && isUpper(c):
			letters := span(s, i, isUpper)
			end := span(s, letters, isDigit)
			word := s[i:end]
			if isCellName(word) {
				code = append(code, instr{op: opRef, ref: word})
				i, wantOperand = end, false
				continue
			}
			fn, ok := functions[word]
			open := span(s, end, func(c byte) bool { return c == ' ' || c == '\t' })
			if !ok || open == len(s) || s[open] != '(' {
				return nil, false
			}
			pending = append(pending, instr{op: fn, argc: 1})
			i = open + 1
		case wantOperand && c == '(':
			pending = append(pending, instr{op: opParen})
			i++
		case wantOperand && c == '-':
			pending = append(pending, instr{op: opNeg})
			i++
		case !wantOperand && binaryOps[c] != 0:
			op := binaryOps[c]
			reduce(precedence(op)) // >= makes operators left-associative
			pending = append(pending, instr{op: op})
			i, wantOperand = i+1, true
		case !wantOperand && c == ',':
			reduce(1)
			if len(pending) == 0 || pending[len(pending)-1].op == opParen {
				return nil, false
			}
			pending[len(pending)-1].argc++
			i, wantOperand = i+1, true
		case !wantOperand && c == ')':
			reduce(1)
			if len(pending) == 0 {
				return nil, false
			}
			if top := pending[len(pending)-1]; top.op != opParen {
				code = append(code, top)
			}
			pending = pending[:len(pending)-1]
			i++
		default:
			return nil, false
		}
	}
	reduce(1)
	if wantOperand || len(pending) > 0 {
		return nil, false
	}
	return code, true
}
