use super::*;
use std::collections::{BTreeMap, BTreeSet};
use std::path::PathBuf;

#[derive(Clone, Default, PartialEq, Debug)]
struct MemFs {
    files: BTreeMap<PathBuf, Vec<u8>>,
    dirs: BTreeSet<PathBuf>,
}

impl MemFs {
    /// A directory `d` holding `retention.conf` and the named empty files.
    fn new(config: &str, names: &[&str]) -> Self {
        let mut fs = MemFs::default();
        fs.dirs.insert("d".into());
        fs.files.insert("d/retention.conf".into(), config.into());
        for name in names {
            fs.files.insert(Path::new("d").join(name), Vec::new());
        }
        fs
    }

    fn has(&self, path: &str) -> bool {
        self.files.contains_key(Path::new(path))
    }
}

impl FileSystem for MemFs {
    fn read(&self, path: &Path) -> io::Result<Vec<u8>> {
        let found = self.files.get(path).cloned();
        found.ok_or_else(|| io::ErrorKind::NotFound.into())
    }

    fn list_files(&self, dir: &Path) -> io::Result<Vec<OsString>> {
        Ok(self
            .files
            .keys()
            .rev() // deliberately unsorted
            .filter(|p| p.parent() == Some(dir))
            .map(|p| p.file_name().unwrap().to_os_string())
            .collect())
    }

    fn create_dir_all(&mut self, path: &Path) -> io::Result<()> {
        self.dirs.insert(path.into());
        Ok(())
    }

    fn move_new(&mut self, from: &Path, to: &Path) -> io::Result<()> {
        if self.files.contains_key(to) || self.dirs.contains(to) {
            return Err(io::ErrorKind::AlreadyExists.into());
        }
        assert!(self.dirs.contains(to.parent().unwrap()));
        let data = self.files.remove(from).ok_or(io::ErrorKind::NotFound)?;
        self.files.insert(to.into(), data);
        Ok(())
    }

    fn remove_file(&mut self, path: &Path) -> io::Result<()> {
        let removed = self.files.remove(path);
        removed.map(drop).ok_or_else(|| io::ErrorKind::NotFound.into())
    }

    fn append(&mut self, path: &Path, data: &[u8]) -> io::Result<()> {
        self.files.entry(path.into()).or_default().extend(data);
        Ok(())
    }
}

struct FixedClock(i64);

impl Clock for FixedClock {
    fn unix_seconds(&self) -> i64 {
        self.0
    }
}

/// 2026-03-11 00:00:00 UTC.
const NOW: i64 = 1_773_187_200;

fn sweep_at(fs: &mut MemFs, now: i64, dry_run: bool) -> (Result<(), Error>, String) {
    let mut out = Vec::new();
    let result = run(fs, &FixedClock(now), Path::new("d"), dry_run, &mut out);
    (result, String::from_utf8(out).unwrap())
}

fn sweep(fs: &mut MemFs, dry_run: bool) -> String {
    let (result, out) = sweep_at(fs, NOW, dry_run);
    result.unwrap();
    out
}

#[test]
fn acts_only_when_age_exceeds_days() {
    let mut fs = MemFs::new(
        ".log 10 delete",
        &["a-2026-02-28.log", "b-2026-03-01.log", "c-2027-01-01.log"],
    );
    assert_eq!(
        sweep(&mut fs, false),
        "delete a-2026-02-28.log\narchived=0 deleted=1 kept=2 ignored=0\n"
    );
    assert!(fs.has("d/b-2026-03-01.log"));
}

#[test]
fn age_changes_at_utc_midnight() {
    let mut fs = MemFs::new(".log 0 delete", &["a-2026-03-10.log"]);
    let (_, out) = sweep_at(&mut fs, NOW - 1, false);
    assert_eq!(out, "archived=0 deleted=0 kept=1 ignored=0\n");
    let (_, out) = sweep_at(&mut fs, NOW, false);
    assert!(out.starts_with("delete a-2026-03-10.log\n"));
}

#[test]
fn archive_collisions_take_the_first_free_name() {
    let mut fs = MemFs::new(".log 1 archive", &["a-2026-01-01.log"]);
    fs.files.insert("d/a-2026-01-01.log".into(), "new".into());
    fs.dirs.insert("d/archive".into());
    fs.files.insert("d/archive/a-2026-01-01.log".into(), "old".into());
    fs.dirs.insert("d/archive/a-2026-01-01.log.1".into());
    sweep(&mut fs, false);
    assert_eq!(fs.files[Path::new("d/archive/a-2026-01-01.log")], b"old");
    assert_eq!(fs.files[Path::new("d/archive/a-2026-01-01.log.2")], b"new");
    assert!(!fs.has("d/a-2026-01-01.log"));
}

#[test]
fn dry_run_prints_the_same_and_changes_nothing() {
    let mut fs = MemFs::new(
        ".log 1 archive\n.tmp 1 delete",
        &["a-2026-01-01.log", "b-2026-01-01.tmp"],
    );
    let before = fs.clone();
    let dry = sweep(&mut fs, true);
    assert_eq!(fs, before);
    assert_eq!(dry, sweep(&mut fs, false));
}

#[test]
fn actions_are_ordered_by_bytes_and_logged() {
    let mut fs = MemFs::new(
        ".log 1 delete",
        &["b-2026-01-01.log", "B-2026-01-01.log"],
    );
    fs.files.insert("d/sweep.log".into(), "earlier\n".into());
    assert_eq!(
        sweep(&mut fs, false),
        "delete B-2026-01-01.log\ndelete b-2026-01-01.log\n\
         archived=0 deleted=2 kept=0 ignored=0\n"
    );
    assert_eq!(
        String::from_utf8_lossy(&fs.files[Path::new("d/sweep.log")]),
        format!(
            "earlier\n{NOW} delete B-2026-01-01.log\n{NOW} delete b-2026-01-01.log\n"
        )
    );
}

#[test]
fn unmatched_files_are_ignored_and_subdirectories_skipped() {
    let mut fs = MemFs::new(
        ".gz 1 delete\n.log 1 delete",
        &[
            "-2026-01-01.log",
            "a-2026-02-30.log",
            "a-2026-1-01.log",
            "a-2026-01-01.tar.gz",
            "a-2026-01-01.log.1",
            "notes.txt",
            "sub/a-2026-01-01.log",
        ],
    );
    assert_eq!(
        sweep(&mut fs, false),
        "archived=0 deleted=0 kept=0 ignored=6\n"
    );
    assert!(!fs.has("d/sweep.log"));
}

#[test]
fn first_matching_rule_wins() {
    let mut fs = MemFs::new(".log 36500 delete\n.log 0 delete", &["a-2000-01-01.log"]);
    assert_eq!(sweep(&mut fs, false), "archived=0 deleted=0 kept=1 ignored=0\n");
}

#[test]
fn accepts_comments_blank_lines_and_extra_spaces() {
    let rules = parse_config(b"# c\n\n   \n.tar.gz   007  archive\n").unwrap();
    assert_eq!(rules.len(), 1);
    assert_eq!(rules[0].suffix, b".tar.gz");
    assert_eq!((rules[0].days, rules[0].action), (7, Action::Archive));
}

#[test]
fn invalid_rule_reports_its_line_and_changes_nothing() {
    for bad in [
        "log 1 delete",
        ". 1 delete",
        ".log -1 delete",
        ".log +1 delete",
        ".log 36501 delete",
        ".log 99999999999 delete",
        ".log 1 remove",
        ".log 1",
        ".log 1 delete x",
        ".log\t1\tdelete",
        " # indented",
    ] {
        let config = format!(".log 0 delete\n# c\n{bad}\nalso bad");
        let mut fs = MemFs::new(&config, &["a-2000-01-01.log"]);
        let before = fs.clone();
        let (result, out) = sweep_at(&mut fs, NOW, false);
        let error = result.unwrap_err();
        assert!(error.to_string().starts_with("retention.conf:3: "), "{bad}");
        assert_eq!(error.exit_code(), 2);
        assert_eq!(out, "");
        assert_eq!(fs, before);
    }
}

#[test]
fn missing_config_is_status_3() {
    let (result, out) = sweep_at(&mut MemFs::default(), NOW, false);
    assert_eq!(result.unwrap_err().exit_code(), 3);
    assert_eq!(out, "");
}

#[test]
fn calendar_dates() {
    assert_eq!(day_number(1970, 1, 1), Some(0));
    assert_eq!(day_number(2000, 3, 1), Some(11_017));
    assert_eq!(day_number(2026, 3, 11), Some(NOW / SECONDS_PER_DAY));
    assert!(day_number(2024, 2, 29).is_some());
    assert!(day_number(2000, 2, 29).is_some());
    for (y, m, d) in [(1900, 2, 29), (2026, 4, 31), (2026, 13, 1), (2026, 0, 1), (2026, 1, 0)] {
        assert_eq!(day_number(y, m, d), None);
    }
}
