"""Builds, walks and drops many binary trees, one tuple per node."""
import sys


def build(depth):
    return (None, None) if depth == 0 else (build(depth - 1), build(depth - 1))


def count(t):
    left, right = t
    return 1 if left is None else 1 + count(left) + count(right)


def main():
    top = int(sys.argv[1])
    print("stretch", count(build(top + 1)))
    long_lived = build(top)
    for depth in range(4, top + 1, 4):
        trees = 1 << (top - depth + 4)
        print(f"{trees} x depth {depth}: {sum(count(build(depth)) for _ in range(trees))}")
    print("long lived", count(long_lived))


if __name__ == "__main__":
    main()
