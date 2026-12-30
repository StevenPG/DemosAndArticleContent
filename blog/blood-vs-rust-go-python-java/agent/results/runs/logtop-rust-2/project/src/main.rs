mod parser;
mod report;

use std::fs::File;
use std::io::{self, BufReader, BufWriter, ErrorKind, Write};
use std::path::Path;
use std::process::ExitCode;

use report::Report;

const EXIT_UNREADABLE: u8 = 3;
const EXIT_USAGE: u8 = 64;

fn main() -> ExitCode {
    let args: Vec<_> = std::env::args_os().skip(1).collect();
    let [file] = args.as_slice() else {
        let _ = writeln!(io::stderr(), "usage: logtop FILE");
        return ExitCode::from(EXIT_USAGE);
    };
    let path = Path::new(file);

    let report = match File::open(path).and_then(|f| Report::read(BufReader::new(f))) {
        Ok(report) => report,
        Err(error) => {
            let _ = writeln!(io::stderr(), "logtop: {}: {error}", path.display());
            return ExitCode::from(EXIT_UNREADABLE);
        }
    };

    match report.write(&mut BufWriter::new(io::stdout().lock())) {
        // A reader such as `head` closing the pipe early is not a failure.
        Err(error) if error.kind() != ErrorKind::BrokenPipe => {
            let _ = writeln!(io::stderr(), "logtop: cannot write output: {error}");
            ExitCode::FAILURE
        }
        _ => ExitCode::SUCCESS,
    }
}
