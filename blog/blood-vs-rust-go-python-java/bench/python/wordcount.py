"""Counts words split on ASCII whitespace and prints the ten most common. Every word becomes an object."""
import sys
from collections import Counter


def main():
    with open(sys.argv[1], "rb") as f:
        counts = Counter(f.read().split())
    top = sorted(counts.items(), key=lambda e: (-e[1], e[0]))[:10]
    sys.stdout.buffer.write(b"".join(b"%b %d\n" % e for e in top))


if __name__ == "__main__":
    main()
