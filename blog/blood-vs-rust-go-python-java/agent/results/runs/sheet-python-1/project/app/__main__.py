import sys

from app.sheet import InputError, render


def main() -> int:
    # latin-1 accepts any byte, so stray non-ASCII is judged by the grammar.
    text = sys.stdin.buffer.read().decode("latin-1")
    try:
        output = render(text)
    except InputError as error:
        print(f"sheet: {error}", file=sys.stderr)
        return 2
    sys.stdout.write(output)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
