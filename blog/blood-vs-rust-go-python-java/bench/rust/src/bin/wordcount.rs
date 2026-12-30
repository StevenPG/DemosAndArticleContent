//! Counts words split on ASCII whitespace and prints the ten most common. Keys borrow from the input.
use std::collections::HashMap;
use std::io::{self, Write};

fn main() -> io::Result<()> {
    let path = std::env::args_os().nth(1).expect("usage: wordcount FILE");
    let data = std::fs::read(path)?;
    let mut counts: HashMap<&[u8], u64> = HashMap::new();
    for word in data.split(|c| matches!(c, b' ' | 9..=13)).filter(|w| !w.is_empty()) {
        *counts.entry(word).or_insert(0) += 1;
    }
    let mut top: Vec<_> = counts.into_iter().collect();
    top.sort_unstable_by(|a, b| b.1.cmp(&a.1).then(a.0.cmp(b.0)));
    let mut out = io::stdout().lock();
    for (word, count) in top.iter().take(10) {
        out.write_all(word)?;
        writeln!(out, " {count}")?;
    }
    Ok(())
}
