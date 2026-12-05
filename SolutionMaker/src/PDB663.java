import java.io.BufferedReader;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;

/** Additive 6-6-3 PDB. Tile IDs 0..14; blank is 15. */
public final class PDB663 implements PatternDatabase {
    private static final int[][] GROUPS = {
        {0, 1, 2, 3, 4, 5}, {8, 9, 10, 12, 13, 14}, {6, 7, 11}
    };
    private static final String[] NAMES = {
        "0_1_2_3_4_5", "8_9_10_12_13_14", "6_7_11"
    };
    private static final int[] GROUP = new int[16];
    private static final int[] SHIFT = new int[16];
    static {
        for (int g = 0; g < GROUPS.length; g++) {
            for (int i = 0; i < GROUPS[g].length; i++) {
                int tile = GROUPS[g][i];
                GROUP[tile] = g;
                SHIFT[tile] = 4 * (GROUPS[g].length - 1 - i);
            }
        }
        GROUP[15] = -1;
    }

    private final Tables tables;
    private final int[] ids = new int[3];
    private final int[] distances = new int[3];
    private int total;

    // Immutable table data shared by all solver instances in this process.
    private static final class Shared {
        static final Tables TABLES = loadDefault();
    }

    public PDB663() { this(Shared.TABLES); }

    private PDB663(Tables tables) { this.tables = tables; }

    private static Tables loadDefault() {
        try {
            return new Tables(findDirectory(), rankedMode());
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot load 663 pattern database", e);
        }
    }

    private static boolean rankedMode() {
        String mode = System.getProperty("pdb663.mode", "ranked");
        if ("ranked".equals(mode)) return true;
        if ("dense".equals(mode)) return false;
        throw new IllegalArgumentException("pdb663.mode must be ranked or dense");
    }

    private static Path findDirectory() throws IOException {
        String override = System.getProperty("pdb663.dir");
        if (override != null) return Paths.get(override);
        for (Path p = Paths.get("").toAbsolutePath(); p != null; p = p.getParent()) {
            Path dir = p.resolve("db/663");
            if (Files.isDirectory(dir)) return dir;
        }
        throw new IOException("db/663 not found; set -Dpdb663.dir=<directory>");
    }

    static int entries(int k, boolean ranked) {
        if (!ranked) return 1 << (4 * k);
        int n = 1;
        for (int i = 0; i < k; i++) n *= 16 - i;
        return n;
    }

    /** Lexicographic rank of a partial permutation of distinct positions. */
    static int rank(int packed, int k) {
        int used = 0, result = 0;
        for (int i = 0; i < k; i++) {
            int p = (packed >>> (4 * (k - 1 - i))) & 15;
            result = result * (16 - i) + p - Integer.bitCount(used & ((1 << p) - 1));
            used |= 1 << p;
        }
        return result;
    }

    private static final class Tables {
        final byte[][] data = new byte[3][];
        final boolean ranked;

        Tables(Path dir, boolean ranked) throws IOException {
            this.ranked = ranked;
            for (int g = 0; g < 3; g++) {
                int k = GROUPS[g].length;
                Path csv = dir.resolve(NAMES[g] + ".csv");
                Path bin = dir.resolve(NAMES[g] + (ranked ? ".ranked.bin" : ".dense.bin"));
                if (ranked && PdbArchive.exists(bin)) {
                    data[g] = PdbArchive.read(bin, GROUPS[g], 0, entries(k, true));
                } else if (Files.exists(bin)) {
                    data[g] = Files.readAllBytes(bin);
                    if (data[g].length != entries(k, ranked)) {
                        throw new IOException("Incorrect binary length: " + bin + "; remove it and reconvert");
                    }
                } else if (!ranked && (PdbArchive.exists(dir.resolve(NAMES[g] + ".ranked.bin")) || Files.exists(dir.resolve(NAMES[g] + ".ranked.bin")))) {
                    byte[] compact = PdbArchive.read(dir.resolve(NAMES[g] + ".ranked.bin"), GROUPS[g], 0, entries(k, true));
                    data[g] = new byte[entries(k, false)];
                    Arrays.fill(data[g], (byte) 255);
                    expandDense(data[g], compact, k, 0, 0, 0, new int[1]);
                } else {
                    data[g] = convert(csv, k, ranked);
                    writeAtomic(bin, data[g]);
                }
                int goal = 0;
                for (int tile : GROUPS[g]) goal = (goal << 4) | tile;
                if (lookup(g, goal) != 0) throw new IOException("Nonzero goal distance: " + bin);
            }
        }

        int lookup(int group, int packed) {
            int index = ranked ? rank(packed, GROUPS[group].length) : packed;
            return Byte.toUnsignedInt(data[group][index]);
        }
    }

    private static void expandDense(byte[] dense, byte[] compact, int k, int depth, int used, int packed, int[] index) {
        if (depth == k) { dense[packed] = compact[index[0]++]; return; }
        for (int p = 0; p < 16; p++) {
            if ((used & (1 << p)) == 0)
                expandDense(dense, compact, k, depth+1, used | (1 << p), (packed << 4) | p, index);
        }
    }

    /** Convert every CSV record without changing its distance; require full coverage. */
    static byte[] convert(Path csv, int k, boolean ranked) throws IOException {
        byte[] data = new byte[entries(k, ranked)];
        // Distances are <= 80 for valid 15-puzzle abstractions; 255 marks missing entries.
        Arrays.fill(data, (byte) 0xFF);
        int count = 0;
        try (BufferedReader reader = Files.newBufferedReader(csv)) {
            String header = reader.readLine();
            if (header == null || header.split(",", -1).length != k + 1) {
                throw new IOException("Invalid CSV header: " + csv);
            }
            String line;
            while ((line = reader.readLine()) != null) {
                String[] fields = line.split(",", -1);
                if (fields.length != k + 1) throw new IOException("Invalid CSV row " + (count + 2));
                int packed = 0, used = 0;
                try {
                    for (int i = 0; i < k; i++) {
                        int p = Integer.parseInt(fields[i].trim());
                        if (p < 0 || p >= 16 || (used & (1 << p)) != 0) {
                            throw new IOException("Invalid tile positions at row " + (count + 2));
                        }
                        used |= 1 << p;
                        packed = (packed << 4) | p;
                    }
                    int distance = Integer.parseInt(fields[k].trim());
                    if (distance < 0 || distance > 80) throw new IOException("Invalid distance at row " + (count + 2));
                    int index = ranked ? rank(packed, k) : packed;
                    if (data[index] != (byte) 0xFF) throw new IOException("Duplicate pattern at row " + (count + 2));
                    data[index] = (byte) distance;
                    count++;
                } catch (NumberFormatException e) {
                    throw new IOException("Invalid number at row " + (count + 2), e);
                }
            }
        }
        if (count != entries(k, true)) throw new IOException("Incomplete CSV: " + csv + " (" + count + " rows)");
        return data;
    }

    private static void writeAtomic(Path bin, byte[] data) throws IOException {
        Path tmp = Files.createTempFile(bin.toAbsolutePath().getParent(), "pdb663-", ".tmp");
        try {
            Files.write(tmp, data);
            Files.move(tmp, bin.toAbsolutePath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (java.nio.file.AtomicMoveNotSupportedException e) {
            Files.move(tmp, bin.toAbsolutePath(), StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    public void initPDB_ID(int[] scram) {
        Arrays.fill(ids, 0);
        int used = 0;
        if (scram.length != 16) throw new IllegalArgumentException("Expected 16 tiles");
        for (int p = 0; p < 16; p++) {
            int tile = scram[p];
            if (tile < 0 || tile > 15 || (used & (1 << tile)) != 0) {
                throw new IllegalArgumentException("Expected a permutation of 0..15");
            }
            used |= 1 << tile;
            if (tile != 15) ids[GROUP[tile]] |= p << SHIFT[tile];
        }
        total = 0;
        for (int g = 0; g < 3; g++) {
            distances[g] = tables.lookup(g, ids[g]);
            total += distances[g];
        }
    }

    public void updatePDB_ID(int tile, int dir) {
        int g = GROUP[tile];
        if (g < 0) return;
        ids[g] += dir << SHIFT[tile];
        int next = tables.lookup(g, ids[g]);
        total += next - distances[g];
        distances[g] = next;
    }

    public int getPDB_Distance() { return total; }

    /** Run with --verify to compare every binary entry against its original CSV. */
    public static void main(String[] args) throws IOException {
        boolean verify = args.length == 1 && "--verify".equals(args[0]);
        if (args.length != 0 && !verify) throw new IllegalArgumentException("Usage: PDB663 [--verify]");
        Path dir = findDirectory();
        boolean ranked = rankedMode();
        Tables tables = new Tables(dir, ranked);
        long bytes = 0;
        for (int g = 0; g < 3; g++) {
            bytes += tables.data[g].length;
            if (verify && !Arrays.equals(tables.data[g], convert(dir.resolve(NAMES[g] + ".csv"), GROUPS[g].length, ranked))) {
                throw new IOException("CSV/binary mismatch: " + NAMES[g]);
            }
        }
        System.out.println((verify ? "Verified " : "Loaded ") + bytes + " bytes (" + (ranked ? "ranked" : "dense") + ")");
    }
}
