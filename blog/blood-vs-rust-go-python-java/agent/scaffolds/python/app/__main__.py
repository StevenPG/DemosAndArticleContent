def greet() -> str:
    return "hello from app"


def main() -> int:
    print(greet())
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
