//! sheet: a tiny spreadsheet evaluator. The rules are in TASK.md.

mod eval;
mod parser;
#[cfg(test)]
mod tests;

use std::io::{self, Read, Write};
use std::process::ExitCode;

fn main() -> ExitCode {
    let mut input = Vec::new();
    if let Err(e) = io::stdin().read_to_end(&mut input) {
        eprintln!("error: cannot read standard input: {e}");
        return ExitCode::FAILURE;
    }
    match eval::evaluate(&input) {
        Ok(output) => match io::stdout().write_all(output.as_bytes()) {
            Ok(()) => ExitCode::SUCCESS,
            Err(e) => {
                eprintln!("error: cannot write standard output: {e}");
                ExitCode::FAILURE
            }
        },
        Err(line) => {
            eprintln!("error: invalid input on line {line}");
            ExitCode::from(2)
        }
    }
}
