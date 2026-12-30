use std::collections::BTreeMap;

use super::*;

/// `None` is a directory, `Some` is a file's contents.
#[derive(Clone, Default, PartialEq, Debug)]
struct MemoryFs(BTreeMap<PathBuf, Option<Vec<u8>>>);

impl MemoryFs {
    fn new(config: &str, files: &[&str]) -> Self {
        let mut fs = MemoryFs::default();
        fs.0.insert("d".into(), None);
        fs.put("d/retention.conf", config);
        for file in files {
            fs.put(&format!("d/{file}"), file);
        }
        fs
    }

    fn put(&mut self, path: &str, data: &str) {
        self.0.insert(path.into(), Some(data.into()));
    }

    fn text(&self, path: &str) -> Option<&str> {
        let data = self.0.get(Path::new(path))?.as_ref()?;
        Some(std::str::from_utf8(data).unwrap())
    }
}

fn not_found() -> io::Error {
    io::ErrorKind::NotFound.into()
}

impl FileSystem for MemoryFs {
    fn is_dir(&self, path: &Path) -> io::Result<bool> {
        Ok(self.0.get(path) == Some(&None))
    }

    fn exists(&self, path: &Path) -> io::Result<bool> {
        Ok(self.0.contains_key(path))
    }

    fn read(&self, path: &Path) -> io::Result<Vec<u8>> {
        self.0.get(path).cloned().flatten().ok_or_else(not_found)
    }

    fn regular_files(&self, dir: &Path) -> io::Result<Vec<OsString>> {
        // Reversed, so that the tests depend on the logic doing the sorting.
        Ok(self
            .0
            .iter()
            .rev()
            .filter(|(path, data)| path.parent() == Some(dir) && data.is_some())
            .map(|(path, _)| path.file_name().unwrap().to_os_string())
            .collect())
    }

    fn create_dir(&mut self, path: &Path) -> io::Result<()> {
        self.0.insert(path.to_path_buf(), None);
        Ok(())
    }

    fn rename(&mut self, from: &Path, to: &Path) -> io::Result<()> {
        assert!(!self.0.contains_key(to), "overwrote {}", to.display());
        let data = self.0.remove(from).ok_or_else(not_found)?;
        self.0.insert(to.to_path_buf(), data);
        Ok(())
    }

    fn remove_file(&mut self, path: &Path) -> io::Result<()> {
        self.0.remove(path).map(drop).ok_or_else(not_found)
    }

    fn append(&mut self, path: &Path, data: &[u8]) -> io::Result<()> {
        let file = self.0.entry(path.to_path_buf()).or_insert(Some(Vec::new()));
        file.as_mut()
            .ok_or_else(|| io::Error::other("is a directory"))?
            .extend_from_slice(data);
        Ok(())
    }
}

struct FixedClock(i64);

impl Clock for FixedClock {
    fn unix_seconds(&self) -> i64 {
        self.0
    }
}

/// 2026-12-30 00:00:00 UTC.
const MIDNIGHT: i64 = 1_798_588_800;

fn run_at(fs: &mut MemoryFs, now: i64, dry_run: bool) -> (Result<(), Error>, String) {
    let mut out = Vec::new();
    let result = sweep(fs, &FixedClock(now), Path::new("d"), dry_run, &mut out);
    (result, String::from_utf8(out).unwrap())
}

fn run(fs: &mut MemoryFs, dry_run: bool) -> String {
    let (result, out) = run_at(fs, MIDNIGHT, dry_run);
    result.unwrap();
    out
}

#[test]
fn age_must_exceed_days() {
    let files = ["a-2026-12-19.log", "a-2026-12-20.log", "a-2027-01-05.log"];
    // Both ends of the same UTC day.
    for now in [MIDNIGHT, MIDNIGHT + 86_399] {
        let mut fs = MemoryFs::new(".log 10 delete", &files);
        let (result, out) = run_at(&mut fs, now, false);
        result.unwrap();
        assert_eq!(
            out,
            "delete a-2026-12-19.log\narchived=0 deleted=1 kept=2 ignored=0\n"
        );
        assert_eq!(fs.text("d/a-2026-12-19.log"), None);
        assert!(fs.text("d/a-2026-12-20.log").is_some());
    }
}

#[test]
fn archive_collisions_take_the_first_free_name() {
    let mut fs = MemoryFs::new(".log 0 archive", &["a-2026-01-01.log"]);
    fs.0.insert("d/archive".into(), None);
    fs.put("d/archive/a-2026-01-01.log", "old");
    fs.0.insert("d/archive/a-2026-01-01.log.1".into(), None);
    let out = run(&mut fs, false);
    assert!(out.starts_with("archive a-2026-01-01.log\n"));
    assert_eq!(fs.text("d/archive/a-2026-01-01.log"), Some("old"));
    assert_eq!(
        fs.text("d/archive/a-2026-01-01.log.2"),
        Some("a-2026-01-01.log")
    );
    assert_eq!(fs.text("d/a-2026-01-01.log"), None);
}

#[test]
fn dry_run_prints_the_same_and_changes_nothing() {
    let mut fs = MemoryFs::new(
        ".log 1 archive\n.tmp 1 delete\n",
        &["b-2026-01-01.tmp", "a-2026-01-01.log", "notes.txt"],
    );
    let before = fs.clone();
    let dry = run(&mut fs, true);
    assert_eq!(fs, before);
    assert_eq!(dry, run(&mut fs, false));
    assert_eq!(
        dry,
        "archive a-2026-01-01.log\ndelete b-2026-01-01.tmp\n\
         archived=1 deleted=1 kept=0 ignored=1\n"
    );
}

#[test]
fn log_is_appended_and_never_counted() {
    let mut fs = MemoryFs::new(".log 1 delete", &["B-2026-01-01.log", "a-2026-01-01.log"]);
    fs.put("d/sweep.log", "earlier\n");
    let out = run(&mut fs, false);
    assert!(out.ends_with("ignored=0\n"));
    assert_eq!(
        fs.text("d/sweep.log"),
        Some(
            "earlier\n1798588800 delete B-2026-01-01.log\n\
             1798588800 delete a-2026-01-01.log\n"
        )
    );
}

#[test]
fn only_exactly_dated_names_match_and_the_first_rule_wins() {
    let ignored = [
        "-2026-01-01.log",
        "a-2026-02-30.log",
        "a-2025-02-29.log",
        "a-2026-13-01.log",
        "a-2026-1-01.log",
        "a_2026-01-01.log",
        "a-2026-01-01.log.1",
        "a-2026-01-01.gz",
        "a-2026-01-01",
        ".log",
    ];
    let mut fs = MemoryFs::new(".tar.gz 0 delete\n.tar.gz 0 archive\n.log 0 delete", &ignored);
    fs.put("d/a-2024-02-29.tar.gz", "");
    assert_eq!(
        run(&mut fs, false),
        "delete a-2024-02-29.tar.gz\narchived=0 deleted=1 kept=0 ignored=10\n"
    );
}

#[test]
fn first_invalid_rule_is_reported_and_nothing_changes() {
    let bad = [
        ".log 1",
        ".log 1 delete extra",
        "log 1 delete",
        ". 1 delete",
        ".log -1 delete",
        ".log +1 delete",
        ".log 36501 delete",
        ".log 99999999999 delete",
        ".log 1 remove",
        ".log\t1\tdelete",
        " # indented",
    ];
    for rule in bad {
        let config = format!("# c\n\n.log 0 delete\n{rule}\nalso bad");
        let mut fs = MemoryFs::new(&config, &["a-2026-01-01.log"]);
        let before = fs.clone();
        let (result, out) = run_at(&mut fs, MIDNIGHT, false);
        let error = result.unwrap_err();
        assert_eq!(error.exit_status(), 2, "{rule}");
        assert!(error.to_string().starts_with("retention.conf:4: "), "{rule}");
        assert_eq!(out, "");
        assert_eq!(fs, before);
    }
}

#[test]
fn limits_and_extra_spaces_are_accepted() {
    let rules = parse_rules(b".a   0  delete\n.b 36500 archive \n   \n").unwrap();
    assert_eq!(rules.len(), 2);
}

#[test]
fn missing_directory_or_config() {
    let mut no_config = MemoryFs::default();
    no_config.0.insert("d".into(), None);
    for mut fs in [MemoryFs::default(), no_config] {
        let (result, out) = run_at(&mut fs, MIDNIGHT, false);
        assert_eq!(result.unwrap_err().exit_status(), 3);
        assert_eq!(out, "");
    }
}

#[test]
fn archive_that_is_a_file_is_an_io_error_even_when_dry() {
    for dry_run in [true, false] {
        let mut fs = MemoryFs::new(".log 0 archive", &["a-2026-01-01.log", "archive"]);
        let before = fs.clone();
        let (result, out) = run_at(&mut fs, MIDNIGHT, dry_run);
        assert_eq!(result.unwrap_err().exit_status(), 1);
        assert_eq!(out, "");
        assert_eq!(fs, before);
    }
}

#[test]
fn calendar() {
    assert_eq!(days_from_date(1970, 1, 1), Some(0));
    assert_eq!(days_from_date(2026, 12, 30), Some(MIDNIGHT / 86_400));
    assert_eq!(days_from_date(2000, 3, 1), Some(11_017));
    assert_eq!(days_from_date(1900, 2, 29), None);
    assert_eq!(days_from_date(2026, 4, 31), None);
    assert_eq!(days_from_date(2026, 1, 0), None);
}
