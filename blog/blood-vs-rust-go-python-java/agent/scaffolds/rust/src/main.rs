fn greet() -> &'static str {
    "hello from app"
}

fn main() {
    println!("{}", greet());
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn greets() {
        assert_eq!(greet(), "hello from app");
    }
}
