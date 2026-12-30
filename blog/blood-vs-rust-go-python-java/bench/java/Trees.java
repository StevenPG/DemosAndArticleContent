/** Builds, walks and drops many binary trees, one heap allocation per node. */
public final class Trees {
    record Tree(Tree left, Tree right) {}

    static Tree build(int depth) {
        return depth == 0 ? new Tree(null, null) : new Tree(build(depth - 1), build(depth - 1));
    }

    static long count(Tree t) {
        return t == null ? 0 : 1 + count(t.left) + count(t.right);
    }

    public static void main(String[] args) {
        int max = Integer.parseInt(args[0]);
        System.out.println("stretch " + count(build(max + 1)));
        Tree longLived = build(max);
        for (int depth = 4; depth <= max; depth += 4) {
            int trees = 1 << (max - depth + 4);
            long total = 0;
            for (int i = 0; i < trees; i++) {
                total += count(build(depth));
            }
            System.out.println(trees + " x depth " + depth + ": " + total);
        }
        System.out.println("long lived " + count(longLived));
    }
}
