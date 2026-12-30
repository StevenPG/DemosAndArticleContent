//! Builds, walks and frees many binary trees, one heap allocation per node.
struct Tree {
    left: Option<Box<Tree>>,
    right: Option<Box<Tree>>,
}

fn build(depth: u32) -> Box<Tree> {
    if depth == 0 {
        return Box::new(Tree { left: None, right: None });
    }
    Box::new(Tree { left: Some(build(depth - 1)), right: Some(build(depth - 1)) })
}

fn count(t: &Option<Box<Tree>>) -> u64 {
    match t {
        None => 0,
        Some(t) => 1 + count(&t.left) + count(&t.right),
    }
}

fn main() {
    let max: u32 = std::env::args().nth(1).and_then(|s| s.parse().ok()).expect("usage: trees DEPTH");
    println!("stretch {}", count(&Some(build(max + 1))));
    let long_lived = Some(build(max));
    for depth in (4..=max).step_by(4) {
        let trees = 1u64 << (max - depth + 4);
        let total: u64 = (0..trees).map(|_| count(&Some(build(depth)))).sum();
        println!("{trees} x depth {depth}: {total}");
    }
    println!("long lived {}", count(&long_lived));
}
