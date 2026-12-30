import sys

from app.sheet import SheetError, run


def main() -> int:
    # latin-1 maps every byte to a character, so odd bytes never fail to decode.
    text = sys.stdin.buffer.read().decode("latin-1")
    try:
        output = run(text)
    except SheetError as error:
        print(error, file=sys.stderr)
        return 2
    sys.stdout.write(output)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
