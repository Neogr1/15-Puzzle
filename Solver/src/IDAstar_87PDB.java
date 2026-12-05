/** Optimal IDA* search using the additive 8-7 PDB. */
public final class IDAstar_87PDB extends Tools {
    private PatternDatabase pdb;
    private final int[] board;
    private final char[] route = new char[MAX_MOVES];
    private static final int[] DIR = {-1, 1, -4, 4};
    private static final char[] LABEL = {'L','R','U','D'};
    private static final int FOUND = -1;
    private int solutionDepth;
    private long nodes;

    public IDAstar_87PDB(int[] scramble) {
        board = scramble.clone();
        if (!valid(board)) throw new IllegalArgumentException("Expected a permutation of 0..15");
        if (!isSolvable(board)) {
            System.out.println("No Solution");
            return;
        }
        pdb = new PDB87();
        pdb.initPDB_ID(board);
        int blank = getEmptyIndex(board);
        for (int bound = pdb.getPDB_Distance(); bound < MAX_MOVES;) {
            int next = search(blank, -1, 0, bound);
            if (next == FOUND) {
                System.out.println("Optimal distance: " + solutionDepth);
                System.out.println(new String(route, 0, solutionDepth));
                System.out.println("Expanded nodes: " + nodes);
                return;
            }
            if (next == Integer.MAX_VALUE) break;
            bound = next;
        }
        System.out.println("No Solution");
    }
    private static boolean valid(int[] b) {
        if (b.length != 16) return false;
        int mask = 0;
        for (int t : b) {
            if (t < 0 || t > 15 || (mask & (1 << t)) != 0) return false;
            mask |= 1 << t;
        }
        return true;
    }
    private int search(int blank, int previous, int depth, int bound) {
        int h = pdb.getPDB_Distance(), f = depth + h;
        if (f > bound) return f;
        if (h == 0) { solutionDepth = depth; return FOUND; }
        nodes++;
        int nextBound = Integer.MAX_VALUE;
        for (int m = 0; m < DIR.length; m++) {
            if (previous >= 0 && m == (previous ^ 1)) continue;
            int d = DIR[m], p = blank + d;
            if (p < 0 || p >= 16 || (Math.abs(d) == 1 && p / 4 != blank / 4)) continue;
            int tile = board[p];
            swap(board, blank, p);
            pdb.updatePDB_ID(tile, -d);
            route[depth] = LABEL[m];
            int r = search(p, m, depth + 1, bound);
            pdb.updatePDB_ID(tile, d);
            swap(board, blank, p);
            if (r == FOUND) return FOUND;
            nextBound = Math.min(nextBound, r);
        }
        return nextBound;
    }
}
