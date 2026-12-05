/** Incremental additive pattern database interface. */
public interface PatternDatabase {
    void initPDB_ID(int[] board);
    void updatePDB_ID(int tile, int dir);
    int getPDB_Distance();
}
