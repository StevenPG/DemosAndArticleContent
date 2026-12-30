package main

import (
	"errors"
	"strconv"
)

type opcode byte

const (
	opNumber opcode = iota
	opRef
	opNeg
	opAdd
	opSub
	opMul
	opDiv
	opMin
	opMax
)

// instruction is one step of an expression compiled to postfix order.
type instruction struct {
	op     opcode
	number int64  // for opNumber
	ref    string // for opRef
}

var errParse = errors.New("invalid expression")

// parser is a recursive descent parser that emits postfix code, so that
// evaluating long operator chains needs no recursion.
type parser struct {
	src  string
	pos  int
	code []instruction
}

func compile(src string) ([]instruction, error) {
	p := parser{src: src}
	if err := p.sum(); err != nil {
		return nil, err
	}
	if p.peek() != 0 || p.pos != len(p.src) {
		return nil, errParse
	}
	return p.code, nil
}

// peek skips blanks and returns the next byte, or 0 at the end.
func (p *parser) peek() byte {
	for p.pos < len(p.src) && (p.src[p.pos] == ' ' || p.src[p.pos] == '\t') {
		p.pos++
	}
	if p.pos == len(p.src) {
		return 0
	}
	return p.src[p.pos]
}

func (p *parser) accept(c byte) bool {
	if p.peek() != c {
		return false
	}
	p.pos++
	return true
}

func (p *parser) emit(op opcode) {
	p.code = append(p.code, instruction{op: op})
}

func (p *parser) sum() error {
	if err := p.product(); err != nil {
		return err
	}
	for {
		var op opcode
		switch {
		case p.accept('+'):
			op = opAdd
		case p.accept('-'):
			op = opSub
		default:
			return nil
		}
		if err := p.product(); err != nil {
			return err
		}
		p.emit(op)
	}
}

func (p *parser) product() error {
	if err := p.unary(); err != nil {
		return err
	}
	for {
		var op opcode
		switch {
		case p.accept('*'):
			op = opMul
		case p.accept('/'):
			op = opDiv
		default:
			return nil
		}
		if err := p.unary(); err != nil {
			return err
		}
		p.emit(op)
	}
}

func (p *parser) unary() error {
	negations := 0
	for p.accept('-') {
		negations++
	}
	if err := p.primary(); err != nil {
		return err
	}
	for range negations {
		p.emit(opNeg)
	}
	return nil
}

func (p *parser) primary() error {
	switch c := p.peek(); {
	case c == '(':
		p.pos++
		if err := p.sum(); err != nil {
			return err
		}
		if !p.accept(')') {
			return errParse
		}
		return nil
	case isDigit(c):
		n, err := strconv.ParseInt(p.run(isDigit), 10, 64)
		if err != nil {
			return errParse
		}
		p.code = append(p.code, instruction{op: opNumber, number: n})
		return nil
	case isUpper(c):
		start := p.pos
		word := p.run(isUpper)
		if digits := p.run(isDigit); digits != "" {
			name := p.src[start:p.pos]
			if !validName(name) {
				return errParse
			}
			p.code = append(p.code, instruction{op: opRef, ref: name})
			return nil
		}
		return p.call(word)
	}
	return errParse
}

// run consumes the longest run of bytes that satisfy match.
func (p *parser) run(match func(byte) bool) string {
	start := p.pos
	for p.pos < len(p.src) && match(p.src[p.pos]) {
		p.pos++
	}
	return p.src[start:p.pos]
}

// call parses the argument list of a function. The arguments are folded
// pairwise as they are evaluated: SUM(a, b, c) compiles like a + b + c.
func (p *parser) call(function string) error {
	var op opcode
	switch function {
	case "SUM":
		op = opAdd
	case "MIN":
		op = opMin
	case "MAX":
		op = opMax
	default:
		return errParse
	}
	if !p.accept('(') {
		return errParse
	}
	if err := p.sum(); err != nil {
		return err
	}
	for p.accept(',') {
		if err := p.sum(); err != nil {
			return err
		}
		p.emit(op)
	}
	if !p.accept(')') {
		return errParse
	}
	return nil
}
