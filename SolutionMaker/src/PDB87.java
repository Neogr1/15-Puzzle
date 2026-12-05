import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;

/** Additive 8-7 PDB; optionally strengthens it by diagonal reflection. */
public final class PDB87 implements PatternDatabase {
    private static final int[][] GROUPS = {
        {0,1,2,3,4,5,6,7}, {8,9,10,11,12,13,14}
    };
    private static final String[] NAMES = {"0_1_2_3_4_5_6_7", "8_9_10_11_12_13_14"};
    private static final int CHUNK_SHIFT = 26;
    private static final int CHUNK_SIZE = 1 << CHUNK_SHIFT;
    private static final int[] GROUP = new int[16], SHIFT = new int[16];
    static {
        Arrays.fill(GROUP, -1);
        for (int g = 0; g < 2; g++) {
            for (int i = 0; i < GROUPS[g].length; i++) {
                int t = GROUPS[g][i];
                GROUP[t] = g;
                SHIFT[t] = 4 * (GROUPS[g].length - 1 - i);
            }
        }
    }
    private static final class Shared {
        static final byte[][][] TABLES = load();
    }

    private final byte[][][] tables = Shared.TABLES;
    private final boolean symmetry = Boolean.parseBoolean(System.getProperty("pdb87.symmetry", "true"));
    private final int[][] ids = new int[2][2], distances = new int[2][2];
    private final int[] totals = new int[2];

    static int entries(int k) {
        int n = 1;
        for (int i = 0; i < k; i++) n *= 16 - i;
        return n;
    }
    static int rank(int packed, int k) {
        int used = 0, r = 0;
        for (int i = 0; i < k; i++) {
            int p = (packed >>> (4 * (k - i - 1))) & 15;
            r = r * (16 - i) + p - Integer.bitCount(used & ((1 << p) - 1));
            used |= 1 << p;
        }
        return r;
    }
    static int transpose(int p) { return (p % 4) * 4 + p / 4; }

    private static Path directory() throws IOException {
        String override = System.getProperty("pdb87.dir");
        if (override != null) return Paths.get(override);
        for (Path p = Paths.get("").toAbsolutePath(); p != null; p = p.getParent()) {
            Path candidate = p.resolve("db/87");
            if (Files.isDirectory(candidate)) return candidate;
        }
        throw new IOException("db/87 not found; generate it with tools/generate_pdb.cpp");
    }
    private static byte[][][] load() {
        try {
            Path dir = directory();
            byte[][][] result = new byte[2][][];
            for (int g = 0; g < 2; g++) {
                int n = entries(GROUPS[g].length);
                result[g] = new byte[(n + CHUNK_SIZE - 1) / CHUNK_SIZE][];
                for (int part = 0; part < result[g].length; part++) {
                    Path path = dir.resolve(String.format(java.util.Locale.ROOT, "%s.ranked.%03d.bin", NAMES[g], part));
                    byte[] data = PdbArchive.read(path, GROUPS[g], part * CHUNK_SIZE, Math.min(CHUNK_SIZE, n - part * CHUNK_SIZE));
                    if (data.length != Math.min(CHUNK_SIZE, n - part * CHUNK_SIZE)) {
                        throw new IOException("Incorrect PDB chunk length: " + path);
                    }
                    result[g][part] = data;
                }
                int goal = 0;
                for (int tile : GROUPS[g]) goal = (goal << 4) | tile;
                int r = rank(goal, GROUPS[g].length);
                if (result[g][r >>> CHUNK_SHIFT][r & (CHUNK_SIZE - 1)] != 0) {
                    throw new IOException("Nonzero goal distance for " + NAMES[g]);
                }
            }
            return result;
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot load 87 PDB; generate its binary chunks first", e);
        }
    }
    private int lookup(int g, int packed) {
        int r = rank(packed, GROUPS[g].length);
        return Byte.toUnsignedInt(tables[g][r >>> CHUNK_SHIFT][r & (CHUNK_SIZE - 1)]);
    }
    @Override public void initPDB_ID(int[] board) {
        if (board.length != 16) throw new IllegalArgumentException("Expected 16 tiles");
        int used = 0;
        for (int[] id : ids) Arrays.fill(id, 0);
        for (int p = 0; p < 16; p++) {
            int tile = board[p];
            if (tile < 0 || tile > 15 || (used & (1 << tile)) != 0) {
                throw new IllegalArgumentException("Expected permutation of 0..15");
            }
            used |= 1 << tile;
            if (tile == 15) continue;
            ids[0][GROUP[tile]] |= p << SHIFT[tile];
            if (symmetry) {
                int t = transpose(tile);
                ids[1][GROUP[t]] |= transpose(p) << SHIFT[t];
            }
        }
        for (int s = 0; s < (symmetry ? 2 : 1); s++) {
            totals[s] = 0;
            for (int g = 0; g < 2; g++) {
                distances[s][g] = lookup(g, ids[s][g]);
                totals[s] += distances[s][g];
            }
        }
    }
    private void update(int s, int tile, int dir) {
        int g = GROUP[tile];
        ids[s][g] += dir << SHIFT[tile];
        int d = lookup(g, ids[s][g]);
        totals[s] += d - distances[s][g];
        distances[s][g] = d;
    }
    @Override public void updatePDB_ID(int tile, int dir) {
        if (tile == 15) return;
        update(0, tile, dir);
        if (symmetry) {
            int d = Math.abs(dir) == 1 ? dir * 4 : dir / 4;
            update(1, transpose(tile), d);
        }
    }
    @Override public int getPDB_Distance() {
        return symmetry ? Math.max(totals[0], totals[1]) : totals[0];
    }
}
