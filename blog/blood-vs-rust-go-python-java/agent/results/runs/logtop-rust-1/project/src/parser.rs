//! Parser for one line of the request log. Nothing is copied out of the line.

/// The required fields of a valid line.
#[derive(Debug, PartialEq, Eq)]
pub struct Record<'a> {
    pub path: &'a [u8],
    pub status: u16,
    pub dur: u64,
}

/// Parses one line, given without its `\n`. Returns `None` for a bad line.
///
/// `keys` is scratch space for finding repeated keys. It is cleared here, and
/// the caller passes the same vector every time to avoid an allocation per line.
pub fn parse_line<'a>(line: &'a [u8], keys: &mut Vec<&'a [u8]>) -> Option<Record<'a>> {
    keys.clear();
    let (mut path, mut status, mut dur) = (None, None, None);
    let mut rest = line;
    loop {
        let (key, value, tail) = next_pair(rest)?;
        keys.push(key);
        match key {
            b"path" => path = Some(value),
            b"status" => status = Some(value),
            b"dur" => dur = Some(value),
            _ => {}
        }
        match tail {
            [] => break,
            [b' ', more @ ..] => rest = more,
            _ => return None,
        }
    }

    // Sorting keeps this fast even for a line with a huge number of keys.
    keys.sort_unstable();
    if keys.windows(2).any(|pair| pair[0] == pair[1]) {
        return None;
    }

    let path = path.filter(|p| !p.is_empty())?;
    let status = status
        .filter(|s| s.len() == 3)
        .and_then(number)
        .filter(|s| (100..=599).contains(s))? as u16;
    let dur = dur.filter(|d| (1..=18).contains(&d.len())).and_then(number)?;
    Some(Record { path, status, dur })
}

/// Splits `key=value` off the front, returning the key, the value without any
/// quotes, and whatever follows the value.
fn next_pair(input: &[u8]) -> Option<(&[u8], &[u8], &[u8])> {
    let key_len = input
        .iter()
        .position(|&b| !matches!(b, b'a'..=b'z' | b'0'..=b'9' | b'_'))?;
    let (key, rest) = input.split_at(key_len);
    let rest = rest.strip_prefix(b"=")?;
    if key.is_empty() {
        return None;
    }
    if let Some(quoted) = rest.strip_prefix(b"\"") {
        let end = quoted.iter().position(|&b| b == b'"')?;
        Some((key, &quoted[..end], &quoted[end + 1..]))
    } else {
        // A `"` or `=` stops the value too; the caller then rejects the line
        // because what follows is not a space.
        let end = rest
            .iter()
            .position(|&b| matches!(b, b' ' | b'"' | b'='))
            .unwrap_or(rest.len());
        Some((key, &rest[..end], &rest[end..]))
    }
}

/// Reads a run of ASCII digits. Callers limit the length, so it cannot overflow.
fn number(digits: &[u8]) -> Option<u64> {
    digits.iter().try_fold(0u64, |n, &b| {
        b.is_ascii_digit().then(|| n * 10 + u64::from(b - b'0'))
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    fn parse(line: &[u8]) -> Option<Record<'_>> {
        parse_line(line, &mut Vec::new())
    }

    fn record(path: &[u8], status: u16, dur: u64) -> Option<Record<'_>> {
        Some(Record { path, status, dur })
    }

    #[test]
    fn parses_fields_in_any_order_and_ignores_extra_keys() {
        assert_eq!(parse(b"path=/a status=200 dur=15"), record(b"/a", 200, 15));
        assert_eq!(
            parse(b"dur=007 user_1= status=404 msg=\"\" path=/b"),
            record(b"/b", 404, 7)
        );
    }

    #[test]
    fn quoted_values_lose_quotes_and_may_hold_spaces_and_equals() {
        assert_eq!(
            parse(b"path=\"/a b=c\" status=\"500\" dur=\"1\""),
            record(b"/a b=c", 500, 1)
        );
    }

    #[test]
    fn borrows_the_path_and_keeps_arbitrary_bytes() {
        let line = b"path=/\xff\t\r status=200 dur=1";
        let path = parse(line).unwrap().path;
        assert_eq!(path, b"/\xff\t\r");
        assert_eq!(path.as_ptr(), line[5..].as_ptr());
    }

    #[test]
    fn rejects_bad_spacing_and_syntax() {
        for line in [
            &b""[..],
            b" path=/a status=200 dur=1",
            b"path=/a status=200 dur=1 ",
            b"path=/a  status=200 dur=1",
            b"path=/a status=200 dur=1 x",
            b"path=/a status=200 dur=1 =v",
            b"path=/a status=200 dur=1 X=v",
            b"path=/a status=200 dur=1 a-b=v",
            b"path=/a status=200 dur=1 q=a=b",
            b"path=/a status=200 dur=1 q=a\"b",
            b"path=/a status=200 dur=1 q=\"open",
            b"path=/a status=200 dur=1 q=\"a\"b",
            b"path=\"/a\"status=200 dur=1",
            b"path=/a\tstatus=200 dur=1",
        ] {
            assert_eq!(parse(line), None, "{}", line.escape_ascii());
        }
    }

    #[test]
    fn rejects_repeated_keys() {
        assert_eq!(parse(b"path=/a status=200 dur=1 path=/a"), None);
        assert_eq!(parse(b"x=1 path=/a status=200 dur=1 x=2"), None);
    }

    #[test]
    fn requires_all_three_keys_and_a_non_empty_path() {
        assert_eq!(parse(b"status=200 dur=1"), None);
        assert_eq!(parse(b"path=/a dur=1"), None);
        assert_eq!(parse(b"path=/a status=200"), None);
        assert_eq!(parse(b"path= status=200 dur=1"), None);
        assert_eq!(parse(b"path=\"\" status=200 dur=1"), None);
    }

    #[test]
    fn checks_status_range_and_shape() {
        let with = |s: &str| format!("path=/a dur=1 status={s}");
        for good in ["100", "599"] {
            assert!(parse(with(good).as_bytes()).is_some(), "{good}");
        }
        for bad in ["", "099", "600", "20", "0200", "+20", "2x0", "200\r"] {
            assert_eq!(parse(with(bad).as_bytes()), None, "{bad}");
        }
    }

    #[test]
    fn checks_dur_length_and_digits() {
        let line = b"path=/a status=200 dur=999999999999999999";
        assert_eq!(parse(line).unwrap().dur, 999_999_999_999_999_999);
        for bad in ["", "1000000000000000000", "-1", "+1", "1.5"] {
            let line = format!("path=/a status=200 dur={bad}");
            assert_eq!(parse(line.as_bytes()), None, "{bad}");
        }
    }
}
