//! Compiles an expression into postfix code and evaluates it.
//! Both steps use explicit stacks, so nesting depth is not limited by the call stack.

/// A cell name. The column is in bijective base 26 (`A` = 1, `Z` = 26, `AA` = 27),
/// so the derived ordering is the output ordering: column, then row.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash, PartialOrd, Ord)]
pub struct CellName {
    pub col: u32,
    pub row: u32,
}

impl CellName {
    /// Parses a complete name: 1-3 upper case letters, then 1-6 digits without a leading zero.
    pub fn parse(text: &[u8]) -> Option<CellName> {
        let split = text.iter().position(|b| !b.is_ascii_uppercase())?;
        let (letters, digits) = text.split_at(split);
        if !(1..=3).contains(&letters.len())
            || !(1..=6).contains(&digits.len())
            || digits[0] == b'0'
            || !digits.iter().all(u8::is_ascii_digit)
        {
            return None;
        }
        let col = letters
            .iter()
            .fold(0, |n, &b| n * 26 + u32::from(b - b'A') + 1);
        let row = digits
            .iter()
            .fold(0, |n, &b| n * 10 + u32::from(b - b'0'));
        Some(CellName { col, row })
    }
}

impl std::fmt::Display for CellName {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        let mut letters = Vec::new();
        let mut col = self.col;
        while col > 0 {
            col -= 1;
            letters.push(char::from(b'A' + (col % 26) as u8));
            col /= 26;
        }
        for c in letters.iter().rev() {
            write!(f, "{c}")?;
        }
        write!(f, "{}", self.row)
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum CellError {
    Parse,
    Cycle,
    Ref,
    Div0,
    Overflow,
}

impl std::fmt::Display for CellError {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.write_str(match self {
            CellError::Parse => "#PARSE",
            CellError::Cycle => "#CYCLE",
            CellError::Ref => "#REF",
            CellError::Div0 => "#DIV0",
            CellError::Overflow => "#OVERFLOW",
        })
    }
}

pub type Value = Result<i64, CellError>;

#[derive(Clone, Copy, Debug)]
pub enum Func {
    Sum,
    Min,
    Max,
}

#[derive(Clone, Copy, Debug)]
pub enum BinOp {
    Add,
    Sub,
    Mul,
    Div,
}

impl BinOp {
    fn precedence(self) -> u8 {
        match self {
            BinOp::Add | BinOp::Sub => 1,
            BinOp::Mul | BinOp::Div => 2,
        }
    }
}

/// One postfix instruction.
#[derive(Clone, Copy, Debug)]
pub enum Op {
    Int(i64),
    Ref(CellName),
    Neg,
    Bin(BinOp),
    /// Applies a function to the given number of values on top of the stack.
    Call(Func, usize),
}

/// An operator or opening bracket waiting for its right-hand side.
enum Pending {
    Neg,
    Bin(BinOp),
    Paren,
    Call(Func, usize),
}

/// Compiles an expression to postfix code.
pub fn compile(text: &[u8]) -> Result<Vec<Op>, CellError> {
    let mut code = Vec::new();
    let mut pending = Vec::new();
    let mut want_operand = true;
    let mut pos = 0;

    while pos < text.len() {
        let start = pos;
        let byte = text[pos];
        pos += 1;
        match byte {
            b' ' | b'\t' => {}
            b'0'..=b'9' if want_operand => {
                pos = skip(text, pos, u8::is_ascii_digit);
                let n = text[start..pos]
                    .iter()
                    .try_fold(0i64, |n, &b| {
                        n.checked_mul(10)?.checked_add(i64::from(b - b'0'))
                    })
                    .ok_or(CellError::Parse)?;
                code.push(Op::Int(n));
                want_operand = false;
            }
            b'A'..=b'Z' if want_operand => {
                let letters_end = skip(text, pos, u8::is_ascii_uppercase);
                pos = skip(text, letters_end, u8::is_ascii_digit);
                if pos > letters_end {
                    let name = CellName::parse(&text[start..pos]).ok_or(CellError::Parse)?;
                    code.push(Op::Ref(name));
                    want_operand = false;
                } else {
                    let func = match &text[start..pos] {
                        b"SUM" => Func::Sum,
                        b"MIN" => Func::Min,
                        b"MAX" => Func::Max,
                        _ => return Err(CellError::Parse),
                    };
                    pos = skip(text, pos, |&b| b == b' ' || b == b'\t');
                    if text.get(pos) != Some(&b'(') {
                        return Err(CellError::Parse);
                    }
                    pos += 1;
                    pending.push(Pending::Call(func, 1));
                }
            }
            b'-' if want_operand => pending.push(Pending::Neg),
            b'(' if want_operand => pending.push(Pending::Paren),
            b'+' | b'-' | b'*' | b'/' if !want_operand => {
                let op = match byte {
                    b'+' => BinOp::Add,
                    b'-' => BinOp::Sub,
                    b'*' => BinOp::Mul,
                    _ => BinOp::Div,
                };
                loop {
                    match pending.last() {
                        Some(Pending::Neg) => code.push(Op::Neg),
                        Some(&Pending::Bin(prev)) if prev.precedence() >= op.precedence() => {
                            code.push(Op::Bin(prev))
                        }
                        _ => break,
                    }
                    pending.pop();
                }
                pending.push(Pending::Bin(op));
                want_operand = true;
            }
            b',' if !want_operand => {
                match unwind(&mut pending, &mut code) {
                    Some(Pending::Call(func, args)) => {
                        pending.push(Pending::Call(func, args + 1))
                    }
                    _ => return Err(CellError::Parse),
                }
                want_operand = true;
            }
            b')' if !want_operand => match unwind(&mut pending, &mut code) {
                Some(Pending::Call(func, args)) => code.push(Op::Call(func, args)),
                Some(Pending::Paren) => {}
                _ => return Err(CellError::Parse),
            },
            _ => return Err(CellError::Parse),
        }
    }

    // Anything returned by `unwind` here is an unclosed bracket.
    if want_operand || unwind(&mut pending, &mut code).is_some() {
        return Err(CellError::Parse);
    }
    Ok(code)
}

fn skip(text: &[u8], from: usize, wanted: impl Fn(&u8) -> bool) -> usize {
    from + text[from..].iter().take_while(|&b| wanted(b)).count()
}

/// Emits pending operators up to the nearest opening bracket, which is removed and returned.
fn unwind(pending: &mut Vec<Pending>, code: &mut Vec<Op>) -> Option<Pending> {
    while let Some(top) = pending.pop() {
        match top {
            Pending::Neg => code.push(Op::Neg),
            Pending::Bin(op) => code.push(Op::Bin(op)),
            bracket => return Some(bracket),
        }
    }
    None
}

/// Runs code produced by [`compile`]. Postfix order is left-to-right evaluation order,
/// so returning at the first failure yields the first error.
pub fn evaluate(code: &[Op], lookup: impl Fn(CellName) -> Value) -> Value {
    const BALANCED: &str = "compiled code is balanced";
    let mut stack: Vec<i64> = Vec::new();
    for &op in code {
        let result = match op {
            Op::Int(n) => n,
            Op::Ref(name) => lookup(name)?,
            Op::Neg => stack
                .pop()
                .expect(BALANCED)
                .checked_neg()
                .ok_or(CellError::Overflow)?,
            Op::Bin(op) => {
                let b = stack.pop().expect(BALANCED);
                let a = stack.pop().expect(BALANCED);
                match op {
                    BinOp::Add => a.checked_add(b),
                    BinOp::Sub => a.checked_sub(b),
                    BinOp::Mul => a.checked_mul(b),
                    BinOp::Div if b == 0 => return Err(CellError::Div0),
                    BinOp::Div => a.checked_div(b),
                }
                .ok_or(CellError::Overflow)?
            }
            Op::Call(func, count) => {
                let args = stack.split_off(stack.len() - count);
                match func {
                    Func::Sum => args
                        .into_iter()
                        .try_fold(0i64, i64::checked_add)
                        .ok_or(CellError::Overflow)?,
                    Func::Min => args.into_iter().min().expect(BALANCED),
                    Func::Max => args.into_iter().max().expect(BALANCED),
                }
            }
        };
        stack.push(result);
    }
    Ok(stack.pop().expect(BALANCED))
}
