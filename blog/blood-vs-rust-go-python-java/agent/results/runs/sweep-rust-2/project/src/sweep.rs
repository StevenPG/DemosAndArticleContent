//! The retention logic. All effects go through `FileSystem`, `Clock` and the output writer.

use std::ffi::{OsStr, OsString};
use std::fmt;
use std::io::{self, Write};
use std::os::unix::ffi::OsStrExt;
use std::path::{Path, PathBuf};

const CONFIG: &str = "retention.conf";
const LOG: &str = "sweep.log";
const ARCHIVE: &str = "archive";
const MAX_DAYS: u32 = 36500;

pub trait Clock {
    fn unix_seconds(&self) -> i64;
}

pub trait FileSystem {
    /// Whether `path` is a directory. A missing path is not.
    fn is_dir(&self, path: &Path) -> io::Result<bool>;
    /// Whether anything at all has this name.
    fn exists(&self, path: &Path) -> io::Result<bool>;
    fn read(&self, path: &Path) -> io::Result<Vec<u8>>;
    /// Names of the regular files directly inside `dir`, in any order.
    fn regular_files(&self, dir: &Path) -> io::Result<Vec<OsString>>;
    fn create_dir(&mut self, path: &Path) -> io::Result<()>;
    fn rename(&mut self, from: &Path, to: &Path) -> io::Result<()>;
    fn remove_file(&mut self, path: &Path) -> io::Result<()>;
    /// Appends to a file, creating it if needed.
    fn append(&mut self, path: &Path, data: &[u8]) -> io::Result<()>;
}

#[derive(Debug)]
pub enum Error {
    Rule { line: usize, reason: &'static str },
    Missing(PathBuf),
    Io(io::Error),
}

impl Error {
    pub fn exit_status(&self) -> u8 {
        match self {
            Error::Rule { .. } => 2,
            Error::Missing(_) => 3,
            Error::Io(_) => 1,
        }
    }
}

impl fmt::Display for Error {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Error::Rule { line, reason } => write!(f, "{CONFIG}:{line}: {reason}"),
            Error::Missing(path) => write!(f, "sweep: {} does not exist", path.display()),
            Error::Io(error) => write!(f, "sweep: {error}"),
        }
    }
}

impl From<io::Error> for Error {
    fn from(error: io::Error) -> Self {
        Error::Io(error)
    }
}

#[derive(Debug, Clone, Copy, PartialEq)]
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

struct Rule {
    suffix: Vec<u8>,
    days: u32,
    action: Action,
}

fn parse_rules(config: &[u8]) -> Result<Vec<Rule>, Error> {
    let mut rules = Vec::new();
    for (index, line) in config.split(|&b| b == b'\n').enumerate() {
        if line.starts_with(b"#") || line.trim_ascii().is_empty() {
            continue;
        }
        let rule = parse_rule(line).map_err(|reason| Error::Rule {
            line: index + 1,
            reason,
        })?;
        rules.push(rule);
    }
    Ok(rules)
}

fn parse_rule(line: &[u8]) -> Result<Rule, &'static str> {
    let fields: Vec<&[u8]> = line
        .split(|&b| b == b' ')
        .filter(|field| !field.is_empty())
        .collect();
    let [suffix, days, action] = fields[..] else {
        return Err("expected SUFFIX DAYS ACTION");
    };
    if suffix.len() < 2 || suffix[0] != b'.' {
        return Err("SUFFIX must be '.' followed by at least one character");
    }
    let days = number(days)
        .filter(|&days| days <= MAX_DAYS)
        .ok_or("DAYS must be a whole number from 0 to 36500")?;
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

/// A non-empty string of decimal digits that fits in a `u32`.
fn number(digits: &[u8]) -> Option<u32> {
    if digits.is_empty() {
        return None;
    }
    digits.iter().try_fold(0u32, |total, &b| {
        let digit = b.is_ascii_digit().then(|| u32::from(b - b'0'))?;
        total.checked_mul(10)?.checked_add(digit)
    })
}

/// Days since 1970-01-01 of a proleptic Gregorian date, or `None` if there is no such date.
fn days_from_date(year: u32, month: u32, day: u32) -> Option<i64> {
    let leap = year % 4 == 0 && (year % 100 != 0 || year % 400 == 0);
    let length = match month {
        1 | 3 | 5 | 7 | 8 | 10 | 12 => 31,
        4 | 6 | 9 | 11 => 30,
        2 if leap => 29,
        2 => 28,
        _ => return None,
    };
    if day < 1 || day > length {
        return None;
    }
    // Count from March so that the leap day falls at the end of the year.
    let year = i64::from(year) - i64::from(month <= 2);
    let era = year.div_euclid(400);
    let year_of_era = year.rem_euclid(400);
    let month_from_march = i64::from((month + 9) % 12);
    let day_of_year = (153 * month_from_march + 2) / 5 + i64::from(day) - 1;
    let day_of_era = year_of_era * 365 + year_of_era / 4 - year_of_era / 100 + day_of_year;
    Some(era * 146_097 + day_of_era - 719_468)
}

/// The date of a name of the exact form `STEM-YYYY-MM-DD` + `suffix`.
fn date_before_suffix(name: &[u8], suffix: &[u8]) -> Option<i64> {
    let rest = name.strip_suffix(suffix)?;
    let (stem, date) = rest.split_at_checked(rest.len().checked_sub(11)?)?;
    if stem.is_empty() || date[0] != b'-' || date[5] != b'-' || date[8] != b'-' {
        return None;
    }
    days_from_date(
        number(&date[1..5])?,
        number(&date[6..8])?,
        number(&date[9..11])?,
    )
}

/// The first rule that matches `name`, with the date found in the name.
fn matching_rule<'a>(rules: &'a [Rule], name: &[u8]) -> Option<(&'a Rule, i64)> {
    rules
        .iter()
        .find_map(|rule| Some((rule, date_before_suffix(name, &rule.suffix)?)))
}

/// The first of `NAME`, `NAME.1`, `NAME.2`, ... that is free in `archive`.
fn free_path(fs: &impl FileSystem, archive: &Path, name: &OsStr) -> io::Result<PathBuf> {
    let mut path = archive.join(name);
    let mut number = 0u64;
    while fs.exists(&path)? {
        number += 1;
        let mut numbered = name.to_os_string();
        numbered.push(format!(".{number}"));
        path = archive.join(numbered);
    }
    Ok(path)
}

pub fn sweep(
    fs: &mut impl FileSystem,
    clock: &impl Clock,
    dir: &Path,
    dry_run: bool,
    out: &mut impl Write,
) -> Result<(), Error> {
    // Checked first: joining onto an empty `dir` would name a file in the current directory.
    if !fs.is_dir(dir)? {
        return Err(Error::Missing(dir.to_path_buf()));
    }
    let config_path = dir.join(CONFIG);
    let config = fs.read(&config_path).map_err(|e| match e.kind() {
        io::ErrorKind::NotFound => Error::Missing(config_path.clone()),
        _ => Error::Io(e),
    })?;
    let rules = parse_rules(&config)?;

    let mut names = fs.regular_files(dir)?;
    names.sort_by(|a, b| a.as_bytes().cmp(b.as_bytes()));

    let today = clock.unix_seconds().div_euclid(86_400);
    let archive = dir.join(ARCHIVE);
    let mut archive_ready = false;
    let (mut archived, mut deleted, mut kept, mut ignored) = (0u64, 0u64, 0u64, 0u64);

    for name in names {
        if name == CONFIG || name == LOG {
            continue;
        }
        let Some((rule, date)) = matching_rule(&rules, name.as_bytes()) else {
            ignored += 1;
            continue;
        };
        if today - date <= i64::from(rule.days) {
            kept += 1;
            continue;
        }
        let path = dir.join(&name);
        match rule.action {
            Action::Delete => {
                if !dry_run {
                    fs.remove_file(&path)?;
                }
                deleted += 1;
            }
            Action::Archive => {
                if !archive_ready {
                    // A dry run must fail here too if `archive` cannot be a directory.
                    if !fs.is_dir(&archive)? {
                        if fs.exists(&archive)? {
                            return Err(Error::Io(io::Error::other(format!(
                                "{} is not a directory",
                                archive.display()
                            ))));
                        }
                        if !dry_run {
                            fs.create_dir(&archive)?;
                        }
                    }
                    archive_ready = true;
                }
                if !dry_run {
                    let target = free_path(fs, &archive, &name)?;
                    fs.rename(&path, &target)?;
                }
                archived += 1;
            }
        }

        let line = [rule.action.name().as_bytes(), b" ", name.as_bytes(), b"\n"].concat();
        // The action has happened, so report it even if logging it fails.
        let logged = if dry_run {
            Ok(())
        } else {
            let mut entry = format!("{} ", clock.unix_seconds()).into_bytes();
            entry.extend_from_slice(&line);
            fs.append(&dir.join(LOG), &entry)
        };
        out.write_all(&line)?;
        logged?;
    }

    writeln!(
        out,
        "archived={archived} deleted={deleted} kept={kept} ignored={ignored}"
    )?;
    out.flush()?;
    Ok(())
}

#[cfg(test)]
mod tests;
