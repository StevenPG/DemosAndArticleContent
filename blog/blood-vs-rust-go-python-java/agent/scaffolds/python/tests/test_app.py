import unittest

from app.__main__ import greet


class GreetTest(unittest.TestCase):
    def test_greet(self) -> None:
        self.assertEqual(greet(), "hello from app")


if __name__ == "__main__":
    unittest.main()
