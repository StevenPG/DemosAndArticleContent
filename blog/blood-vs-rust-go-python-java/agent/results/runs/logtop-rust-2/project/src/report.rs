//! Streams a log, aggregates per path and prints the most expensive paths.

use std::collections::HashMap;
use std::io::{self, BufRead, Write};

use crate::parser::{Record, parse_line};

const TOP: usize = 5;

#[derive(Default)]
struct Stats {
    count: u64,
    errors: u64,
    total: i64,
    max: i64,
}

impl Stats {
    fn add(&mut self, record: &Record) {
        self.count += 1;
        self.errors += u64::from(record.status >= 500);
        self.total += record.dur;
        self.max = self.max.max(record.dur);
    }
}

#[derive(Default)]
pub struct Report {
    paths: HashMap<Vec<u8>, Stats>,
    lines: u64,
    bad: u64,
}

impl Report {
    /// Reads the whole input, reusing one line buffer.
    pub fn read(mut input: impl BufRead) -> io::Result<Report> {
        let mut report = Report::default();
        let mut buffer = Vec::new();
        while input.read_until(b'\n', &mut buffer)? != 0 {
            report.add_line(buffer.strip_suffix(b"\n").unwrap_or(&buffer));
            buffer.clear();
        }
        Ok(report)
    }

    fn add_line(&mut self, line: &[u8]) {
        if line.is_empty() {
            return;
        }
        self.lines += 1;
        let Some(record) = parse_line(line) else {
            self.bad += 1;
            return;
        };
        match self.paths.get_mut(record.path) {
            Some(stats) => stats.add(&record),
            None => {
                let mut stats = Stats::default();
                stats.add(&record);
                self.paths.insert(record.path.to_vec(), stats);
            }
        }
    }

    pub fn write(&self, out: &mut impl Write) -> io::Result<()> {
        let mut ranked: Vec<_> = self.paths.iter().collect();
        ranked.sort_unstable_by(|(path_a, a), (path_b, b)| {
            b.total.cmp(&a.total).then_with(|| path_a.cmp(path_b))
        });
        for (path, s) in ranked.into_iter().take(TOP) {
            out.write_all(path)?;
            writeln!(
                out,
                " count={} errors={} total={} max={}",
                s.count, s.errors, s.total, s.max
            )?;
        }
        writeln!(out, "lines={} bad={}", self.lines, self.bad)?;
        out.flush()
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn run(input: &[u8]) -> Vec<u8> {
        let mut out = Vec::new();
        Report::read(input).unwrap().write(&mut out).unwrap();
        out
    }

    #[test]
    fn empty_input() {
        assert_eq!(run(b""), b"lines=0 bad=0\n");
        assert_eq!(run(b"\n\n"), b"lines=0 bad=0\n");
    }

    #[test]
    fn aggregates_and_counts_bad_and_unterminated_lines() {
        let input = b"path=/a status=500 dur=5\n\nnonsense\npath=/a status=499 dur=3";
        assert_eq!(
            run(input),
            b"/a count=2 errors=1 total=8 max=5\nlines=3 bad=1\n"
        );
    }

    #[test]
    fn keeps_top_five_sorted_by_total_then_path_bytes() {
        let mut input = Vec::new();
        for (path, dur) in [("f", 1), ("e", 2), ("\u{e9}", 3), ("z", 3), ("B", 3), ("a", 9)] {
            input.extend_from_slice(format!("path={path} status=200 dur={dur}\n").as_bytes());
        }
        let out = String::from_utf8(run(&input)).unwrap();
        let paths: Vec<_> = out.lines().map(|l| l.split(' ').next().unwrap()).collect();
        assert_eq!(paths, ["a", "B", "z", "\u{e9}", "e", "lines=6"]);
    }
}
