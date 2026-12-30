//! Reads a whole sheet and evaluates its cells in dependency order.

use std::collections::HashMap;

use crate::expr::{CellError, CellName, Op, Value, compile, evaluate};

/// A line that is neither ignorable nor a definition. Holds its 1-based number.
#[derive(Debug, PartialEq, Eq)]
pub struct BadLine(pub usize);

type Definition = Result<Vec<Op>, CellError>;

/// Parses the input into definitions. The last definition of a cell wins.
fn parse(input: &[u8]) -> Result<HashMap<CellName, Definition>, BadLine> {
    let mut cells = HashMap::new();
    for (index, line) in input.split(|&b| b == b'\n').enumerate() {
        // Accept CRLF line endings.
        let line = line.strip_suffix(b"\r").unwrap_or(line);
        match trim(line).first() {
            None | Some(b'#') => continue,
            Some(_) => {}
        }
        let bad = BadLine(index + 1);
        let Some(equals) = line.iter().position(|&b| b == b'=') else {
            return Err(bad);
        };
        let Some(name) = CellName::parse(trim(&line[..equals])) else {
            return Err(bad);
        };
        cells.insert(name, compile(&line[equals + 1..]));
    }
    Ok(cells)
}

/// Strips spaces and tabs from both ends.
fn trim(mut text: &[u8]) -> &[u8] {
    while let [b' ' | b'\t', rest @ ..] = text {
        text = rest;
    }
    while let [rest @ .., b' ' | b'\t'] = text {
        text = rest;
    }
    text
}

/// Evaluates every cell, returning results in output order.
pub fn solve(input: &[u8]) -> Result<Vec<(CellName, Value)>, BadLine> {
    let mut cells: Vec<(CellName, Definition)> = parse(input)?.into_iter().collect();
    cells.sort_unstable_by_key(|cell| cell.0);
    let index: HashMap<CellName, usize> = cells
        .iter()
        .enumerate()
        .map(|(i, cell)| (cell.0, i))
        .collect();

    // Topological sort over references to defined cells. A cell is never released
    // exactly when it can reach a cycle, so those keep their initial `Cycle` value.
    let mut waiting = vec![0usize; cells.len()];
    let mut dependents = vec![Vec::new(); cells.len()];
    for (i, (_, definition)) in cells.iter().enumerate() {
        for op in definition.iter().flatten() {
            if let Op::Ref(name) = op
                && let Some(&target) = index.get(name)
            {
                waiting[i] += 1;
                dependents[target].push(i);
            }
        }
    }

    let mut values: Vec<Value> = vec![Err(CellError::Cycle); cells.len()];
    let mut ready: Vec<usize> = (0..cells.len()).filter(|&i| waiting[i] == 0).collect();
    while let Some(i) = ready.pop() {
        values[i] = match &cells[i].1 {
            Ok(code) => evaluate(code, |name| match index.get(&name) {
                Some(&target) => values[target],
                None => Err(CellError::Ref),
            }),
            Err(error) => Err(*error),
        };
        for &dependent in &dependents[i] {
            waiting[dependent] -= 1;
            if waiting[dependent] == 0 {
                ready.push(dependent);
            }
        }
    }

    Ok(cells.iter().map(|cell| cell.0).zip(values).collect())
}

#[cfg(test)]
mod tests {
    use super::*;

    fn run(input: &str) -> String {
        solve(input.as_bytes())
            .unwrap()
            .into_iter()
            .map(|(name, value)| match value {
                Ok(n) => format!("{name} = {n}\n"),
                Err(e) => format!("{name} = {e}\n"),
            })
            .collect()
    }

    /// The result of a single expression placed in `A1`.
    fn one(expr: &str) -> String {
        let out = run(&format!("A1 = {expr}"));
        out.trim_end().strip_prefix("A1 = ").unwrap().to_string()
    }

    fn check(cases: &[(&str, &str)]) {
        for (expr, expected) in cases {
            assert_eq!(one(expr), *expected, "{expr}");
        }
    }

    #[test]
    fn arithmetic() {
        check(&[
            ("1 + 2 * 3", "7"),
            ("10 - 4 - 3", "3"),
            ("100 / 10 / 5", "2"),
            ("(1+2)*3", "9"),
            ("-7 / 2", "-3"),
            ("--3", "3"),
            ("2 * -3", "-6"),
            ("-(1 + 2) * 3", "-9"),
            ("\t007\t", "7"),
        ]);
    }

    #[test]
    fn functions() {
        check(&[
            ("SUM(1, 2, 3)", "6"),
            ("MIN (4, -2, 9)", "-2"),
            ("MAX(1+1, SUM(2, MIN(3)))*2", "10"),
        ]);
    }

    #[test]
    fn parse_errors() {
        for expr in [
            "", "+1", "1 +", "1 2", "(1", "1)", "()", "SUM()", "SUM(1,)", "SUM", "SUM 1",
            "sum(1)", "AVG(1)", "(1, 2)", "1, 2", "a1", "A0", "A01", "AAAA1", "A1234567",
            "A1B", "1 = 1", "1.5", "9223372036854775808",
        ] {
            assert_eq!(one(expr), "#PARSE", "{expr}");
        }
    }

    #[test]
    fn arithmetic_errors() {
        check(&[
            ("9223372036854775807", "9223372036854775807"),
            ("-9223372036854775807 - 1", "-9223372036854775808"),
            ("9223372036854775807 + 1", "#OVERFLOW"),
            ("-(-9223372036854775807 - 1)", "#OVERFLOW"),
            ("(-9223372036854775807 - 1) / -1", "#OVERFLOW"),
            ("4611686018427387904 * 2", "#OVERFLOW"),
            ("SUM(9223372036854775807, 1, -1)", "#OVERFLOW"),
            ("1 / 0", "#DIV0"),
            ("1/0 + B1", "#DIV0"),
            ("B1 + 1/0", "#REF"),
            ("MIN(1, B1, 1/0)", "#REF"),
        ]);
    }

    #[test]
    fn references_and_error_propagation() {
        assert_eq!(
            run("A1 = B1 + C1\nB1 = 2\nC1 = B1 * B1\nD1 = E1\nE1 = 1/0\nF1 = )\nG1 = F1"),
            "A1 = 6\nB1 = 2\nC1 = 4\nD1 = #DIV0\nE1 = #DIV0\nF1 = #PARSE\nG1 = #PARSE\n"
        );
    }

    #[test]
    fn cycles_take_priority() {
        assert_eq!(
            run("A1 = 1/0 + B1\nB1 = C1\nC1 = B1\nD1 = D1\nE1 = Z9 + A1\nF1 = F1 +"),
            "A1 = #CYCLE\nB1 = #CYCLE\nC1 = #CYCLE\nD1 = #CYCLE\nE1 = #CYCLE\nF1 = #PARSE\n"
        );
    }

    #[test]
    fn ordering_and_redefinition() {
        assert_eq!(
            run("AB1=1\nB1=1\nAA1=1\nA10=1\nZ1=1\nA2=1\nZZZ999999=1\nA2=5"),
            "A2 = 5\nA10 = 1\nB1 = 1\nZ1 = 1\nAA1 = 1\nAB1 = 1\nZZZ999999 = 1\n"
        );
    }

    #[test]
    fn ignored_and_bad_lines() {
        assert_eq!(run("\n \t\n  # A1 = 2\n\tA1\t=\t3 \r\n"), "A1 = 3\n");
        for line in ["hello", "a1 = 1", "A0 = 1", "= 1", "A 1 = 1", "A1 + 1"] {
            let input = format!("A1 = 1\n\n{line}\n");
            assert_eq!(solve(input.as_bytes()), Err(BadLine(3)), "{line}");
        }
    }

    #[test]
    fn long_chain_and_deep_nesting() {
        let mut input: String = (1..50_000)
            .map(|i| format!("A{i} = A{} + 1\n", i + 1))
            .collect();
        input.push_str("A50000 = 1\n");
        assert!(run(&input).starts_with("A1 = 50000\n"));

        let nested = format!("{}1{}", "(".repeat(100_000), ")".repeat(100_000));
        assert_eq!(one(&nested), "1");
        assert_eq!(one(&format!("{}1", "-".repeat(100_001))), "-1");
    }
}
