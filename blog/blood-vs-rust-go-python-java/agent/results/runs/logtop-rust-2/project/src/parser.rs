//! Parser for one request log line. Nothing is copied: fields borrow from the line.

use std::collections::HashSet;

/// The fields of a valid line that the report needs.
#[derive(Debug, PartialEq, Eq)]
pub struct Record<'a> {
    pub path: &'a [u8],
    pub status: u16,
    pub dur: i64,
}

/// Keys seen on one line. Allocates only for lines with unusually many keys,
/// and stays fast on them.
struct Keys<'a> {
    few: [&'a [u8]; 16],
    len: usize,
    many: HashSet<&'a [u8]>,
}

impl<'a> Keys<'a> {
    fn new() -> Self {
        Keys {
            few: [&[]; 16],
            len: 0,
            many: HashSet::new(),
        }
    }

    /// Returns false if the key was already present.
    fn insert(&mut self, key: &'a [u8]) -> bool {
        if self.few[..self.len].contains(&key) {
            return false;
        }
        if self.len < self.few.len() {
            self.few[self.len] = key;
            self.len += 1;
            true
        } else {
            self.many.insert(key)
        }
    }
}

/// Parses a line given without its terminating `\n`. Returns `None` for a bad line.
pub fn parse_line(line: &[u8]) -> Option<Record<'_>> {
    let mut keys = Keys::new();
    let (mut path, mut status, mut dur) = (None, None, None);
    let mut rest = line;

    loop {
        let key_len = rest
            .iter()
            .position(|&b| !matches!(b, b'a'..=b'z' | b'0'..=b'9' | b'_'))?;
        let (key, tail) = rest.split_at(key_len);
        if key.is_empty() || !keys.insert(key) {
            return None;
        }
        let tail = tail.strip_prefix(b"=")?;

        let (value, tail) = if let Some(quoted) = tail.strip_prefix(b"\"") {
            let end = quoted.iter().position(|&b| b == b'"')?;
            (&quoted[..end], &quoted[end + 1..])
        } else {
            let end = tail
                .iter()
                .position(|&b| matches!(b, b' ' | b'"' | b'='))
                .unwrap_or(tail.len());
            tail.split_at(end)
        };

        match key {
            b"path" if !value.is_empty() => path = Some(value),
            b"path" => return None,
            b"status" => status = Some(parse_status(value)?),
            b"dur" => dur = Some(parse_dur(value)?),
            _ => {}
        }

        if tail.is_empty() {
            break;
        }
        // Exactly one space, followed by another pair.
        rest = tail.strip_prefix(b" ")?;
    }

    Some(Record {
        path: path?,
        status: status?,
        dur: dur?,
    })
}

fn parse_status(value: &[u8]) -> Option<u16> {
    match value {
        [a @ b'1'..=b'5', b @ b'0'..=b'9', c @ b'0'..=b'9'] => {
            Some(u16::from(a - b'0') * 100 + u16::from(b - b'0') * 10 + u16::from(c - b'0'))
        }
        _ => None,
    }
}

/// 1 to 18 digits always fits in an `i64`.
fn parse_dur(value: &[u8]) -> Option<i64> {
    if !(1..=18).contains(&value.len()) || !value.iter().all(u8::is_ascii_digit) {
        return None;
    }
    Some(value.iter().fold(0, |n, &b| n * 10 + i64::from(b - b'0')))
}

#[cfg(test)]
mod tests {
    use super::*;

    fn record(path: &[u8], status: u16, dur: i64) -> Option<Record<'_>> {
        Some(Record { path, status, dur })
    }

    #[test]
    fn parses_required_keys_in_any_order_and_ignores_others() {
        assert_eq!(
            parse_line(b"dur=15 method=GET status=200 path=/a x_1="),
            record(b"/a", 200, 15)
        );
    }

    #[test]
    fn borrows_path_from_the_line() {
        let line = b"path=/a status=200 dur=1";
        let path = parse_line(line).unwrap().path;
        assert_eq!(path.as_ptr(), line[5..].as_ptr());
    }

    #[test]
    fn quoted_values_may_hold_spaces_and_equals() {
        assert_eq!(
            parse_line(b"path=\"/a b=c\" status=\"404\" dur=\"7\" q=\"\""),
            record(b"/a b=c", 404, 7)
        );
    }

    #[test]
    fn keeps_non_utf8_and_control_bytes() {
        assert_eq!(
            parse_line(b"path=/\xff\t\x00 status=200 dur=1"),
            record(b"/\xff\t\x00", 200, 1)
        );
    }

    #[test]
    fn rejects_bad_spacing() {
        for line in [
            &b" path=/a status=200 dur=1"[..],
            b"path=/a status=200 dur=1 ",
            b"path=/a  status=200 dur=1",
            b"path=\"/a\"status=200 dur=1",
            b" ",
        ] {
            assert_eq!(parse_line(line), None, "{line:?}");
        }
    }

    #[test]
    fn rejects_bad_keys_and_values() {
        for extra in [
            "K=1", "a-b=1", "=1", "k", "k=a=b", "k=a\"b", "k=\"open", "k=\"a\"b",
        ] {
            let line = format!("path=/a status=200 dur=1 {extra}");
            assert_eq!(parse_line(line.as_bytes()), None, "{extra}");
        }
    }

    #[test]
    fn rejects_missing_required_keys_and_empty_path() {
        for line in [
            &b"status=200 dur=1"[..],
            b"path=/a dur=1",
            b"path=/a status=200",
            b"path= status=200 dur=1",
            b"path=\"\" status=200 dur=1",
        ] {
            assert_eq!(parse_line(line), None, "{line:?}");
        }
    }

    #[test]
    fn rejects_duplicate_keys_even_past_the_inline_capacity() {
        assert_eq!(parse_line(b"path=/a status=200 dur=1 dur=1"), None);
        let mut line = b"path=/a status=200 dur=1".to_vec();
        for i in 0..40 {
            line.extend_from_slice(format!(" k{i}=v").as_bytes());
        }
        assert!(parse_line(&line).is_some());
        for dup in [" path=/b", " k0=v", " k39=v"] {
            let bad = [&line[..], dup.as_bytes()].concat();
            assert_eq!(parse_line(&bad), None, "{dup}");
        }
    }

    #[test]
    fn checks_status_range_and_form() {
        for (status, ok) in [
            ("100", true),
            ("599", true),
            ("099", false),
            ("600", false),
            ("20", false),
            ("2000", false),
            ("2x0", false),
            ("200\r", false),
        ] {
            let line = format!("path=/a dur=1 status={status}");
            assert_eq!(parse_line(line.as_bytes()).is_some(), ok, "{status:?}");
        }
    }

    #[test]
    fn checks_dur_length_and_digits() {
        let parse = |dur: &str| {
            let line = format!("path=/a status=200 dur={dur}");
            parse_line(line.as_bytes()).map(|r| r.dur)
        };
        assert_eq!(parse("0"), Some(0));
        assert_eq!(parse("999999999999999999"), Some(999_999_999_999_999_999));
        for bad in ["", "1000000000000000000", "-1", "+1", "1.5"] {
            assert_eq!(parse(bad), None, "{bad}");
        }
    }
}
