// Builds, walks and drops many binary trees, one heap allocation per node.
package main

import (
	"fmt"
	"os"
	"strconv"
)

type tree struct{ left, right *tree }

func build(depth int) *tree {
	if depth == 0 {
		return &tree{}
	}
	return &tree{build(depth - 1), build(depth - 1)}
}

func (t *tree) count() uint64 {
	if t == nil {
		return 0
	}
	return 1 + t.left.count() + t.right.count()
}

func main() {
	maxDepth, err := strconv.Atoi(os.Args[1])
	if err != nil {
		fmt.Fprintln(os.Stderr, err)
		os.Exit(2)
	}
	fmt.Println("stretch", build(maxDepth+1).count())
	longLived := build(maxDepth)
	for depth := 4; depth <= maxDepth; depth += 4 {
		trees := 1 << (maxDepth - depth + 4)
		var total uint64
		for range trees {
			total += build(depth).count()
		}
		fmt.Printf("%d x depth %d: %d\n", trees, depth, total)
	}
	fmt.Println("long lived", longLived.count())
}
