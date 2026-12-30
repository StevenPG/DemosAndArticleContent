mod real;
mod sweep;

use std::ffi::OsString;
use std::io;
use std::path::PathBuf;
use std::process::ExitCode;

const USAGE: &str = "usage: run.sh [--dry-run] DIR";

/// Returns the directory and whether this is a dry run, or `None` on wrong usage.
fn parse_args(args: &[OsString]) -> Option<(PathBuf, bool)> {
    let (dir, dry_run) = match args {
        [dir] => (dir, false),
        [flag, dir] if flag == "--dry-run" => (dir, true),
        _ => return None,
    };
    if dir.as_encoded_bytes().starts_with(b"-") {
        return None;
    }
    Some((PathBuf::from(dir), dry_run))
}

fn main() -> ExitCode {
    let args: Vec<OsString> = std::env::args_os().skip(1).collect();
    let Some((dir, dry_run)) = parse_args(&args) else {
        eprintln!("{USAGE}");
        return ExitCode::from(64);
    };
    let result = sweep::sweep(
        &mut real::RealFs,
        &real::SystemClock,
        &dir,
        dry_run,
        &mut io::stdout().lock(),
    );
    match result {
        Ok(()) => ExitCode::SUCCESS,
        Err(error) => {
            eprintln!("{error}");
            ExitCode::from(error.exit_status())
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn parse(args: &[&str]) -> Option<(PathBuf, bool)> {
        parse_args(&args.iter().map(OsString::from).collect::<Vec<_>>())
    }

    #[test]
    fn command_line() {
        assert_eq!(parse(&["d"]), Some(("d".into(), false)));
        assert_eq!(parse(&["--dry-run", "d"]), Some(("d".into(), true)));
        for bad in [
            &[][..],
            &["--dry-run"],
            &["--force"],
            &["d", "--dry-run"],
            &["a", "b"],
            &["--dry-run", "a", "b"],
        ] {
            assert_eq!(parse(bad), None, "{bad:?}");
        }
    }
}
