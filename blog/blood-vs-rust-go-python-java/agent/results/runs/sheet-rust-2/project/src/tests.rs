use crate::eval::evaluate;

/// The result of `expr` as cell ZZ9, given some other definitions.
fn result_with(others: &str, expr: &str) -> String {
    let output = evaluate(format!("{others}\nZZ9 = {expr}").as_bytes()).unwrap();
    let line = output.lines().find(|l| l.starts_with("ZZ9 = ")).unwrap();
    line["ZZ9 = ".len()..].to_string()
}

fn check(cases: &[(&str, &str)]) {
    for &(expr, expected) in cases {
        assert_eq!(result_with("", expr), expected, "{expr}");
    }
}

#[test]
fn arithmetic() {
    check(&[
        ("1 + 2 * 3", "7"),
        ("(1+2)*3", "9"),
        ("10 - 4 - 3", "3"),
        ("100 / 10 / 5", "2"),
        ("-7 / 2", "-3"),
        ("--3", "3"),
        ("2 * -3", "-6"),
        ("-(2 + 3) * 2", "-10"),
        ("\t007 ", "7"),
    ]);
}

#[test]
fn functions() {
    check(&[
        ("SUM(1, 2, 3)", "6"),
        ("MIN (4, -2, 9)", "-2"),
        ("MAX(4, -2, 9)", "9"),
        ("SUM(5)", "5"),
        ("-MAX(1, MIN(8, SUM(2, 3) * 2), (4))", "-8"),
    ]);
}

#[test]
fn parse_errors() {
    for expr in [
        "",
        "+1",
        "1 +",
        "1 2",
        "(1",
        "1)",
        "()",
        "SUM()",
        "SUM(1,)",
        "SUM 1",
        "SUM((1, 2))",
        "(1, 2)",
        "sum(1)",
        "AVG(1)",
        "A0",
        "A01",
        "AAAA1",
        "A1234567",
        "A1B",
        "1 = 1",
        "9223372036854775808",
        "-9223372036854775808",
        "1 / 0 +",
    ] {
        assert_eq!(result_with("", expr), "#PARSE", "{expr:?}");
    }
}

#[test]
fn overflow_and_division() {
    let min = "(-9223372036854775807 - 1)";
    check(&[
        ("9223372036854775807", "9223372036854775807"),
        ("9223372036854775807 + 1", "#OVERFLOW"),
        ("9223372036854775807 * 2 / 2", "#OVERFLOW"),
        (&format!("-{min}"), "#OVERFLOW"),
        (&format!("{min} / -1"), "#OVERFLOW"),
        ("SUM(9223372036854775807, 1, -1)", "#OVERFLOW"),
        ("SUM(9223372036854775807, 1, 1/0)", "#OVERFLOW"),
        ("1 / 0", "#DIV0"),
    ]);
}

#[test]
fn first_error_wins() {
    check(&[
        ("1/0 + B1", "#DIV0"),
        ("B1 + 1/0", "#REF"),
        ("MIN(1, B1, 1/0)", "#REF"),
    ]);
    assert_eq!(result_with("A1 = 1 +", "A1 + B1"), "#PARSE");
}

#[test]
fn cycles() {
    assert_eq!(result_with("A1 = A1", "A1"), "#CYCLE");
    assert_eq!(result_with("A1 = B1\nB1 = A1", "1/0 + A1"), "#CYCLE");
    assert_eq!(result_with("", "B1 + ZZ9"), "#CYCLE");
    // A cell that does not parse has no references.
    assert_eq!(result_with("A1 = ZZ9 +", "A1"), "#PARSE");
}

#[test]
fn output_order_and_redefinition() {
    let input = b"# comment\n\nAB1=1\n  B2 = 2\nAA1 = 3\n\tB10 = 4\nZ1 = 5\nA1 = A1\n \t\nA1 = 6";
    assert_eq!(
        evaluate(input).unwrap(),
        "A1 = 6\nB2 = 2\nB10 = 4\nZ1 = 5\nAA1 = 3\nAB1 = 1\n"
    );
    assert_eq!(evaluate(b"").unwrap(), "");
}

#[test]
fn bad_lines() {
    for line in [
        "A1",
        "= 1",
        "a1 = 1",
        "A0 = 1",
        "A 1 = 1",
        "ABCD1 = 1",
        "A1234567 = 1",
    ] {
        let input = format!("B1 = 1\n\n{line}\nalso bad");
        assert_eq!(evaluate(input.as_bytes()), Err(3), "{line:?}");
    }
}

#[test]
fn long_chain_and_deep_nesting() {
    let mut input = String::new();
    for row in 1..50_000 {
        input += &format!("A{row} = A{} + 1\n", row + 1);
    }
    input += "A50000 = 1\n";
    assert!(evaluate(input.as_bytes())
        .unwrap()
        .starts_with("A1 = 50000\n"));

    let nested = format!("{}1{}", "(".repeat(100_000), ")".repeat(100_000));
    assert_eq!(result_with("", &nested), "1");
    assert_eq!(result_with("", &format!("{}1", "-".repeat(100_001))), "-1");
}
