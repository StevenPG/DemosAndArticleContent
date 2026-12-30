//! The retention logic. It reaches the outside world only through
//! [`FileSystem`], [`Clock`] and the output writer it is given.

use std::ffi::{OsStr, OsString};
use std::fmt;
use std::io::{self, Write};
use std::os::unix::ffi::OsStrExt;
use std::path::Path;

const CONFIG: &str = "retention.conf";
const LOG: &str = "sweep.log";
const ARCHIVE: &str = "archive";
const MAX_DAYS: u32 = 36500;
const SECONDS_PER_DAY: i64 = 86_400;

pub trait FileSystem {
    fn read(&self, path: &Path) -> io::Result<Vec<u8>>;
    /// Names of the regular files directly inside `dir`, in any order.
    fn list_files(&self, dir: &Path) -> io::Result<Vec<OsString>>;
    fn create_dir_all(&mut self, path: &Path) -> io::Result<()>;
    /// Moves `from` to `to`; fails with `AlreadyExists` if `to` is taken.
    fn move_new(&mut self, from: &Path, to: &Path) -> io::Result<()>;
    fn remove_file(&mut self, path: &Path) -> io::Result<()>;
    /// Appends to `path`, creating it if needed.
    fn append(&mut self, path: &Path, data: &[u8]) -> io::Result<()>;
}

pub trait Clock {
    fn unix_seconds(&self) -> i64;
}

#[derive(Debug)]
pub enum Error {
    Config { line: usize, reason: &'static str },
    Missing(String),
    Io(String),
}

impl Error {
    pub fn exit_code(&self) -> u8 {
        match self {
            Error::Config { .. } => 2,
            Error::Missing(_) => 3,
            Error::Io(_) => 1,
        }
    }
}

impl fmt::Display for Error {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Error::Config { line, reason } => write!(f, "{CONFIG}:{line}: {reason}"),
            Error::Missing(message) | Error::Io(message) => write!(f, "sweep: {message}"),
        }
    }
}

fn io_error(path: &Path) -> impl FnOnce(io::Error) -> Error + '_ {
    move |e| Error::Io(format!("{}: {e}", path.display()))
}

#[derive(Clone, Copy, Debug, PartialEq)]
enum Action {
    Archive,
    Delete,
}

impl Action {
    fn name(self) -> &'static str {
        match self {
            Action::Archive => "archive",
            Action::Delete => "delete",
        }
    }
}

#[derive(Debug)]
struct Rule {
    suffix: Vec<u8>,
    days: u32,
    action: Action,
}

fn parse_rule(line: &[u8]) -> Result<Rule, &'static str> {
    let fields: Vec<&[u8]> = line.split(|&b| b == b' ').filter(|f| !f.is_empty()).collect();
    let &[suffix, days, action] = fields.as_slice() else {
        return Err("expected three fields: SUFFIX DAYS ACTION");
    };
    if suffix.len() < 2 || suffix[0] != b'.' {
        return Err("SUFFIX must be '.' followed by at least one character");
    }
    if !days.iter().all(u8::is_ascii_digit) {
        return Err("DAYS must be a whole number in decimal digits");
    }
    let days = days
        .iter()
        .try_fold(0u32, |n, d| {
            n.checked_mul(10)?.checked_add(u32::from(d - b'0'))
        })
        .filter(|&n| n <= MAX_DAYS)
        .ok_or("DAYS must be from 0 to 36500")?;
    let action = match action {
        b"archive" => Action::Archive,
        b"delete" => Action::Delete,
        _ => return Err("ACTION must be 'archive' or 'delete'"),
    };
    Ok(Rule {
        suffix: suffix.to_vec(),
        days,
        action,
    })
}

fn parse_config(text: &[u8]) -> Result<Vec<Rule>, Error> {
    let mut rules = Vec::new();
    for (index, line) in text.split(|&b| b == b'\n').enumerate() {
        let line = line.strip_suffix(b"\r").unwrap_or(line);
        if line.starts_with(b"#") || line.trim_ascii().is_empty() {
            continue;
        }
        rules.push(parse_rule(line).map_err(|reason| Error::Config {
            line: index + 1,
            reason,
        })?);
    }
    Ok(rules)
}

/// Days from 1970-01-01 to a Gregorian date, or `None` if there is no such date.
fn day_number(year: i64, month: i64, day: i64) -> Option<i64> {
    let leap = year % 4 == 0 && (year % 100 != 0 || year % 400 == 0);
    let length = match month {
        1 | 3 | 5 | 7 | 8 | 10 | 12 => 31,
        4 | 6 | 9 | 11 => 30,
        2 if leap => 29,
        2 => 28,
        _ => return None,
    };
    if !(1..=length).contains(&day) {
        return None;
    }
    // Count in years that start on 1 March, so that leap days fall at the end.
    let y = if month <= 2 { year - 1 } else { year };
    let era = y.div_euclid(400);
    let year_of_era = y.rem_euclid(400);
    let day_of_year = (153 * ((month + 9) % 12) + 2) / 5 + day - 1;
    let day_of_era = year_of_era * 365 + year_of_era / 4 - year_of_era / 100 + day_of_year;
    Some(era * 146_097 + day_of_era - 719_468)
}

/// The day number of `name`, if it is `STEM-YYYY-MM-DD` followed by `suffix`.
fn date_before_suffix(name: &[u8], suffix: &[u8]) -> Option<i64> {
    let head = name.strip_suffix(suffix)?;
    let (stem, date) = head.split_at_checked(head.len().checked_sub(11)?)?;
    let [b'-', y1, y2, y3, y4, b'-', m1, m2, b'-', d1, d2] = *date else {
        return None;
    };
    if stem.is_empty() {
        return None;
    }
    let number = |digits: &[u8]| {
        digits.iter().try_fold(0i64, |n, d| {
            d.is_ascii_digit().then(|| n * 10 + i64::from(d - b'0'))
        })
    };
    day_number(
        number(&[y1, y2, y3, y4])?,
        number(&[m1, m2])?,
        number(&[d1, d2])?,
    )
}

/// Moves `dir/name` into `dir/archive` under the first free name.
fn archive(fs: &mut impl FileSystem, dir: &Path, name: &OsStr) -> Result<(), Error> {
    let archive = dir.join(ARCHIVE);
    fs.create_dir_all(&archive).map_err(io_error(&archive))?;
    let source = dir.join(name);
    let mut target = name.to_os_string();
    for n in 1u64.. {
        match fs.move_new(&source, &archive.join(&target)) {
            Err(e) if e.kind() == io::ErrorKind::AlreadyExists => {
                target = name.to_os_string();
                target.push(format!(".{n}"));
            }
            result => return result.map_err(io_error(&source)),
        }
    }
    unreachable!("ran out of archive names")
}

fn print_line(out: &mut impl Write, parts: &[&[u8]]) -> Result<(), Error> {
    out.write_all(&[&parts.concat(), &b"\n"[..]].concat())
        .and_then(|()| out.flush())
        .map_err(|e| Error::Io(format!("standard output: {e}")))
}

/// Applies the policy in `dir/retention.conf` to the files in `dir`.
pub fn run(
    fs: &mut impl FileSystem,
    clock: &impl Clock,
    dir: &Path,
    dry_run: bool,
    out: &mut impl Write,
) -> Result<(), Error> {
    let config = dir.join(CONFIG);
    // Joining onto an empty path would silently mean the current directory.
    if dir.as_os_str().is_empty() {
        return Err(Error::Missing("directory name is empty".into()));
    }
    let text = fs.read(&config).map_err(|e| match e.kind() {
        io::ErrorKind::NotFound | io::ErrorKind::NotADirectory => {
            Error::Missing(format!("{}: {e}", config.display()))
        }
        _ => io_error(&config)(e),
    })?;
    let rules = parse_config(&text)?;

    let mut names = fs.list_files(dir).map_err(io_error(dir))?;
    names.sort_by(|a, b| a.as_bytes().cmp(b.as_bytes()));

    let today = clock.unix_seconds().div_euclid(SECONDS_PER_DAY);
    let (mut archived, mut deleted, mut kept, mut ignored) = (0u64, 0u64, 0u64, 0u64);
    for name in names {
        if name == CONFIG || name == LOG {
            continue;
        }
        let matched = rules.iter().find_map(|rule| {
            date_before_suffix(name.as_bytes(), &rule.suffix).map(|date| (rule, date))
        });
        let Some((rule, date)) = matched else {
            ignored += 1;
            continue;
        };
        if today - date <= i64::from(rule.days) {
            kept += 1;
            continue;
        }
        match rule.action {
            Action::Archive => archived += 1,
            Action::Delete => deleted += 1,
        }
        let verb = rule.action.name();
        let mut logged = Ok(());
        if !dry_run {
            match rule.action {
                Action::Archive => archive(fs, dir, &name)?,
                Action::Delete => {
                    let path = dir.join(&name);
                    fs.remove_file(&path).map_err(io_error(&path))?;
                }
            }
            let mut entry = format!("{} {verb} ", clock.unix_seconds()).into_bytes();
            entry.extend_from_slice(name.as_bytes());
            entry.push(b'\n');
            let log = dir.join(LOG);
            logged = fs.append(&log, &entry).map_err(io_error(&log));
        }
        // The action has happened, so report it even if logging it failed.
        print_line(out, &[verb.as_bytes(), b" ", name.as_bytes()])?;
        logged?;
    }
    let summary =
        format!("archived={archived} deleted={deleted} kept={kept} ignored={ignored}");
    print_line(out, &[summary.as_bytes()])
}

#[cfg(test)]
mod tests;
