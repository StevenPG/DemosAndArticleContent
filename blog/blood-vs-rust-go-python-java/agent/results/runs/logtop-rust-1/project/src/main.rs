mod parser;

use std::cmp::Reverse;
use std::collections::HashMap;
use std::io::{self, Write};
use std::process::ExitCode;

const TOP: usize = 5;

#[derive(Default)]
struct Stats {
    count: u64,
    errors: u64,
    total: u64,
    max: u64,
}

/// Builds the whole report for a log. Paths are borrowed from `log`.
fn report(log: &[u8]) -> Vec<u8> {
    let mut paths: HashMap<&[u8], Stats> = HashMap::new();
    let mut keys = Vec::new();
    let (mut lines, mut bad) = (0u64, 0u64);

    for line in log.split(|&b| b == b'\n').filter(|line| !line.is_empty()) {
        lines += 1;
        let Some(record) = parser::parse_line(line, &mut keys) else {
            bad += 1;
            continue;
        };
        let stats = paths.entry(record.path).or_default();
        stats.count += 1;
        stats.errors += u64::from(record.status >= 500);
        stats.total += record.dur;
        stats.max = stats.max.max(record.dur);
    }

    let mut ranked: Vec<_> = paths.into_iter().collect();
    ranked.sort_unstable_by_key(|&(path, ref stats)| (Reverse(stats.total), path));

    let mut out = Vec::new();
    for (path, s) in ranked.iter().take(TOP) {
        out.extend_from_slice(path);
        out.extend_from_slice(
            format!(
                " count={} errors={} total={} max={}\n",
                s.count, s.errors, s.total, s.max
            )
            .as_bytes(),
        );
    }
    out.extend_from_slice(format!("lines={lines} bad={bad}\n").as_bytes());
    out
}

fn main() -> ExitCode {
    let args: Vec<_> = std::env::args_os().skip(1).collect();
    let [file] = args.as_slice() else {
        eprintln!("usage: run.sh FILE");
        return ExitCode::from(64);
    };
    let log = match std::fs::read(file) {
        Ok(log) => log,
        Err(error) => {
            eprintln!("cannot read {}: {error}", file.display());
            return ExitCode::from(3);
        }
    };
    let mut stdout = io::stdout().lock();
    if let Err(error) = stdout.write_all(&report(&log)).and_then(|()| stdout.flush()) {
        eprintln!("cannot write output: {error}");
        return ExitCode::FAILURE;
    }
    ExitCode::SUCCESS
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn empty_log() {
        assert_eq!(report(b""), b"lines=0 bad=0\n");
        assert_eq!(report(b"\n\n"), b"lines=0 bad=0\n");
    }

    #[test]
    fn aggregates_and_counts_bad_lines() {
        let log = b"path=/a status=499 dur=5\n\nnonsense\npath=/a status=500 dur=3";
        assert_eq!(
            report(log),
            b"/a count=2 errors=1 total=8 max=5\nlines=3 bad=1\n"
        );
    }

    #[test]
    fn keeps_top_five_by_total_then_path_bytes() {
        let mut log = Vec::new();
        for (path, dur) in [("f", 1), ("e", 2), ("\u{e9}", 3), ("z", 3), ("B", 3), ("a", 9)] {
            log.extend_from_slice(format!("path={path} status=200 dur={dur}\n").as_bytes());
        }
        let text = String::from_utf8(report(&log)).unwrap();
        let names: Vec<_> = text.lines().map(|l| l.split(' ').next().unwrap()).collect();
        assert_eq!(names, ["a", "B", "z", "\u{e9}", "e", "lines=6"]);
    }
}
