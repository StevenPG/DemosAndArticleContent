mod real;
mod sweep;

use std::ffi::OsString;
use std::io::Write;
use std::os::unix::ffi::OsStrExt;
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
    // Anything that looks like an option is a mistake, not a directory name.
    let bytes = dir.as_bytes();
    if bytes.len() > 1 && bytes[0] == b'-' {
        return None;
    }
    Some((PathBuf::from(dir), dry_run))
}

fn main() -> ExitCode {
    let args: Vec<OsString> = std::env::args_os().skip(1).collect();
    let Some((dir, dry_run)) = parse_args(&args) else {
        let _ = writeln!(std::io::stderr(), "{USAGE}");
        return ExitCode::from(64);
    };
    let result = sweep::run(
        &mut real::RealFs,
        &real::SystemClock,
        &dir,
        dry_run,
        &mut std::io::stdout().lock(),
    );
    match result {
        Ok(()) => ExitCode::SUCCESS,
        Err(error) => {
            let _ = writeln!(std::io::stderr(), "{error}");
            ExitCode::from(error.exit_code())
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
    fn accepts_the_two_valid_forms() {
        assert_eq!(parse(&["d"]), Some(("d".into(), false)));
        assert_eq!(parse(&["--dry-run", "d"]), Some(("d".into(), true)));
    }

    #[test]
    fn rejects_everything_else() {
        for args in [
            &[][..],
            &["--dry-run"],
            &["--help"],
            &["a", "b"],
            &["d", "--dry-run"],
            &["--dry-run", "--dry-run"],
            &["--dry-run", "d", "e"],
        ] {
            assert_eq!(parse(args), None, "{args:?}");
        }
    }
}
