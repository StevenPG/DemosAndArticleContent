//! Orders cells by their references and evaluates them.

use std::collections::HashMap;
use std::fmt::Write;

use crate::parser::{parse_expr, trim, Binary, Instr, Name};

#[derive(Clone, Copy, PartialEq, Debug)]
enum Error {
    Parse,
    Cycle,
    Ref,
    Div0,
    Overflow,
}

impl Error {
    fn label(self) -> &'static str {
        match self {
            Error::Parse => "#PARSE",
            Error::Cycle => "#CYCLE",
            Error::Ref => "#REF",
            Error::Div0 => "#DIV0",
            Error::Overflow => "#OVERFLOW",
        }
    }
}

type Value = Result<i64, Error>;

/// Reads the definitions, keeping the last one for each name. On a bad line,
/// returns its 1-based number.
fn read_sheet(input: &[u8]) -> Result<HashMap<Name, &[u8]>, usize> {
    let mut cells = HashMap::new();
    for (index, line) in input.split(|&b| b == b'\n').enumerate() {
        // Accept CRLF line endings.
        let line = trim(line.strip_suffix(b"\r").unwrap_or(line));
        if line.is_empty() || line[0] == b'#' {
            continue;
        }
        let bad_line = index + 1;
        let equals = line.iter().position(|&b| b == b'=').ok_or(bad_line)?;
        let name = Name::parse(trim(&line[..equals])).ok_or(bad_line)?;
        cells.insert(name, &line[equals + 1..]);
    }
    Ok(cells)
}

fn apply(op: Binary, a: i64, b: i64) -> Value {
    let result = match op {
        Binary::Add => a.checked_add(b),
        Binary::Sub => a.checked_sub(b),
        Binary::Mul => a.checked_mul(b),
        Binary::Div if b == 0 => return Err(Error::Div0),
        Binary::Div => a.checked_div(b),
        Binary::Min => Some(a.min(b)),
        Binary::Max => Some(a.max(b)),
    };
    result.ok_or(Error::Overflow)
}

/// Runs postfix code. Instructions are in left-to-right evaluation order, so
/// returning at the first failure yields the first error met.
fn run(code: &[Instr], lookup: impl Fn(Name) -> Value) -> Value {
    // The parser only produces well-formed code, so the stack cannot underflow.
    const WELL_FORMED: &str = "well-formed postfix code";
    let mut stack = Vec::new();
    for &instr in code {
        let value = match instr {
            Instr::Const(value) => value,
            Instr::Load(name) => lookup(name)?,
            Instr::Neg => {
                let a: i64 = stack.pop().expect(WELL_FORMED);
                a.checked_neg().ok_or(Error::Overflow)?
            }
            Instr::Apply(op) => {
                let b = stack.pop().expect(WELL_FORMED);
                let a = stack.pop().expect(WELL_FORMED);
                apply(op, a, b)?
            }
        };
        stack.push(value);
    }
    Ok(stack.pop().expect(WELL_FORMED))
}

/// Evaluates a whole sheet into the output text, or returns the number of the
/// first bad line.
pub fn evaluate(input: &[u8]) -> Result<String, usize> {
    let mut cells: Vec<(Name, &[u8])> = read_sheet(input)?.into_iter().collect();
    cells.sort_unstable_by_key(|&(name, _)| name);

    let index: HashMap<Name, usize> = cells
        .iter()
        .enumerate()
        .map(|(i, &(name, _))| (name, i))
        .collect();
    let code: Vec<Option<Vec<Instr>>> = cells.iter().map(|&(_, e)| parse_expr(e)).collect();

    // Topological sort: a cell is ready once all the cells it references are
    // done. Cells that never become ready are exactly those that can reach a
    // cycle, so they keep the initial `#CYCLE`.
    let mut waiting = vec![0usize; cells.len()];
    let mut dependents = vec![Vec::new(); cells.len()];
    for (i, code) in code.iter().enumerate() {
        for instr in code.iter().flatten() {
            if let Instr::Load(name) = instr {
                if let Some(&j) = index.get(name) {
                    waiting[i] += 1;
                    dependents[j].push(i);
                }
            }
        }
    }
    let mut ready: Vec<usize> = (0..cells.len()).filter(|&i| waiting[i] == 0).collect();
    let mut values: Vec<Value> = vec![Err(Error::Cycle); cells.len()];
    while let Some(i) = ready.pop() {
        values[i] = match &code[i] {
            None => Err(Error::Parse),
            Some(code) => run(code, |name| match index.get(&name) {
                Some(&j) => values[j],
                None => Err(Error::Ref),
            }),
        };
        for &d in &dependents[i] {
            waiting[d] -= 1;
            if waiting[d] == 0 {
                ready.push(d);
            }
        }
    }

    let mut output = String::new();
    for (&(name, _), value) in cells.iter().zip(&values) {
        // Writing to a String cannot fail.
        let _ = match value {
            Ok(v) => writeln!(output, "{name} = {v}"),
            Err(e) => writeln!(output, "{name} = {}", e.label()),
        };
    }
    Ok(output)
}
