package main

import "testing"

func TestGreet(t *testing.T) {
	if got := greet(); got != "hello from app" {
		t.Fatalf("greet() = %q", got)
	}
}
