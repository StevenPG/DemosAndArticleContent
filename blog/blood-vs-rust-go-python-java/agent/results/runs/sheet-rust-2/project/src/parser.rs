//! Turns lines and expressions into data. Nothing here recurses, so the
//! nesting depth of an expression is limited only by memory.

/// A cell name. The derived ordering is the output ordering: shorter column
/// names first, then alphabetically, then by row number.
#[derive(Clone, Copy, PartialEq, Eq, PartialOrd, Ord, Hash, Debug)]
pub struct Name {
    len: u8,
    column: [u8; 3],
    row: u32,
}

impl std::fmt::Display for Name {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        for &letter in &self.column[..usize::from(self.len)] {
            write!(f, "{}", char::from(letter))?;
        }
        write!(f, "{}", self.row)
    }
}

impl Name {
    /// Builds a name from its two parts, or `None` if either is out of bounds.
    fn new(letters: &[u8], digits: &[u8]) -> Option<Name> {
        if !(1..=3).contains(&letters.len())
            || !letters.iter().all(u8::is_ascii_uppercase)
            || !(1..=6).contains(&digits.len())
            || !digits.iter().all(u8::is_ascii_digit)
            || digits[0] == b'0'
        {
            return None;
        }
        let mut column = [0; 3];
        column[..letters.len()].copy_from_slice(letters);
        let row = digits
            .iter()
            .fold(0, |row, d| row * 10 + u32::from(d - b'0'));
        Some(Name {
            len: letters.len() as u8,
            column,
            row,
        })
    }

    /// Parses a whole string as a name.
    pub fn parse(text: &[u8]) -> Option<Name> {
        let split = text.iter().position(|b| !b.is_ascii_uppercase())?;
        Name::new(&text[..split], &text[split..])
    }
}

#[derive(Clone, Copy, PartialEq, Debug)]
pub enum Binary {
    Add,
    Sub,
    Mul,
    Div,
    Min,
    Max,
}

/// One instruction of an expression in postfix order.
#[derive(Clone, Copy, PartialEq, Debug)]
pub enum Instr {
    Const(i64),
    Load(Name),
    Neg,
    Apply(Binary),
}

/// An entry of the operator stack.
enum Pending {
    Neg,
    Infix(Binary),
    Paren,
    /// An open function call. `has_previous` is set after the first comma.
    Call {
        combine: Binary,
        has_previous: bool,
    },
}

fn precedence(op: Binary) -> u8 {
    match op {
        Binary::Mul | Binary::Div => 2,
        _ => 1,
    }
}

/// Emits pending operators that bind at least as tightly as `min`, stopping at
/// any open parenthesis or call.
fn reduce(stack: &mut Vec<Pending>, code: &mut Vec<Instr>, min: u8) {
    while let Some(top) = stack.last() {
        let instr = match *top {
            Pending::Neg => Instr::Neg,
            Pending::Infix(op) if precedence(op) >= min => Instr::Apply(op),
            _ => break,
        };
        code.push(instr);
        stack.pop();
    }
}

/// Removes and returns the longest prefix of `text` whose bytes satisfy `keep`.
fn take<'a>(text: &mut &'a [u8], keep: fn(&u8) -> bool) -> &'a [u8] {
    let end = text.iter().position(|b| !keep(b)).unwrap_or(text.len());
    let (head, tail) = text.split_at(end);
    *text = tail;
    head
}

fn is_blank(b: &u8) -> bool {
    matches!(b, b' ' | b'\t')
}

pub fn trim(mut text: &[u8]) -> &[u8] {
    take(&mut text, is_blank);
    while let Some((last, rest)) = text.split_last() {
        if !is_blank(last) {
            break;
        }
        text = rest;
    }
    text
}

/// Compiles an expression to postfix code; `None` means `#PARSE`.
///
/// Function calls are folded as they go (`SUM(a,b,c)` becomes `a b + c +`), so
/// an overflowing partial sum is reported before later arguments are looked at.
pub fn parse_expr(mut text: &[u8]) -> Option<Vec<Instr>> {
    let mut code = Vec::new();
    let mut stack = Vec::new();
    let mut want_operand = true;

    loop {
        take(&mut text, is_blank);
        let Some(&first) = text.first() else { break };

        if want_operand {
            if first.is_ascii_digit() {
                let digits = take(&mut text, u8::is_ascii_digit);
                let value = std::str::from_utf8(digits).ok()?.parse().ok()?;
                code.push(Instr::Const(value));
                want_operand = false;
            } else if first.is_ascii_uppercase() {
                let letters = take(&mut text, u8::is_ascii_uppercase);
                let digits = take(&mut text, u8::is_ascii_digit);
                if digits.is_empty() {
                    let combine = match letters {
                        b"SUM" => Binary::Add,
                        b"MIN" => Binary::Min,
                        b"MAX" => Binary::Max,
                        _ => return None,
                    };
                    take(&mut text, is_blank);
                    text = text.strip_prefix(b"(")?;
                    stack.push(Pending::Call {
                        combine,
                        has_previous: false,
                    });
                } else {
                    code.push(Instr::Load(Name::new(letters, digits)?));
                    want_operand = false;
                }
            } else {
                stack.push(match first {
                    b'-' => Pending::Neg,
                    b'(' => Pending::Paren,
                    _ => return None,
                });
                text = &text[1..];
            }
            continue;
        }

        text = &text[1..];
        let op = match first {
            b'+' => Binary::Add,
            b'-' => Binary::Sub,
            b'*' => Binary::Mul,
            b'/' => Binary::Div,
            b',' => {
                reduce(&mut stack, &mut code, 0);
                let Some(Pending::Call {
                    combine,
                    has_previous,
                }) = stack.last_mut()
                else {
                    return None;
                };
                if *has_previous {
                    code.push(Instr::Apply(*combine));
                }
                *has_previous = true;
                want_operand = true;
                continue;
            }
            b')' => {
                reduce(&mut stack, &mut code, 0);
                match stack.pop()? {
                    Pending::Call {
                        combine,
                        has_previous: true,
                    } => code.push(Instr::Apply(combine)),
                    Pending::Call { .. } | Pending::Paren => {}
                    Pending::Neg | Pending::Infix(_) => return None,
                }
                continue;
            }
            _ => return None,
        };
        reduce(&mut stack, &mut code, precedence(op));
        stack.push(Pending::Infix(op));
        want_operand = true;
    }

    reduce(&mut stack, &mut code, 0);
    (!want_operand && stack.is_empty()).then_some(code)
}
