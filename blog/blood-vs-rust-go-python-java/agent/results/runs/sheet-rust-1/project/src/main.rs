mod expr;
mod sheet;

use std::io::{self, Read, Write};
use std::process::ExitCode;

fn main() -> ExitCode {
    let mut input = Vec::new();
    if let Err(error) = io::stdin().read_to_end(&mut input) {
        eprintln!("cannot read standard input: {error}");
        return ExitCode::FAILURE;
    }
    let results = match sheet::solve(&input) {
        Ok(results) => results,
        Err(sheet::BadLine(number)) => {
            eprintln!("line {number}: expected `NAME = EXPR`");
            return ExitCode::from(2);
        }
    };
    if let Err(error) = print(&results) {
        eprintln!("cannot write standard output: {error}");
        return ExitCode::FAILURE;
    }
    ExitCode::SUCCESS
}

fn print(results: &[(expr::CellName, expr::Value)]) -> io::Result<()> {
    let mut out = io::BufWriter::new(io::stdout().lock());
    for (name, value) in results {
        match value {
            Ok(number) => writeln!(out, "{name} = {number}")?,
            Err(error) => writeln!(out, "{name} = {error}")?,
        }
    }
    out.flush()
}
