# 15-Puzzle

## 6-6-3 pattern database

The 663 solver now supports two lossless binary layouts (one unsigned byte per distance).

| Layout | Total bytes | Indexing |
| --- | ---: | --- |
| Legacy CSV | 198,865,512 | CSV tile positions and distance |
| Ranked (default) | 11,534,880 | Compact partial permutation rank |
| Dense | 33,558,528 | Original packed position ID |

The binary files are generated automatically from the existing CSVs if missing.
Conversion streams records into byte arrays, checks the number of distinct valid patterns,
and rejects invalid distances or duplicate rows. A failed conversion does not replace an
existing binary. The original CSVs are retained until the complete conversion has been verified.

### Compile and convert (JDK 11+, from the repository root)

```sh
javac Solver/src/*.java
java -cp Solver/src PDB663 --verify
java -Dpdb663.mode=dense -cp Solver/src PDB663 --verify
```

The `--verify` option compares every binary array entry against a fresh conversion of the
corresponding CSV, including unused entries in dense mode. Once the ranked files are
verified, they alone are sufficient for ranked-mode solving; archive the CSVs before
removing them. Keep only the chosen binary layout if disk space is the priority.

### Run

```sh
java -cp Solver/src Main
java -Dpdb663.mode=dense -cp Solver/src Main
```

Choose solver 4. Both Solver and SolutionMaker use the same layout and API.
The loader searches parent directories for `db/663`; alternatively set
`-Dpdb663.dir=/path/to/db/663`. If a CSV changes, delete its cached binary and reconvert.
Binary tables are shared across solver instances, but incremental IDs and distances are
instance-local. Updating a tile recomputes only its own group's distance.

### Tests

```sh
javac -d out Solver/src/PDB663.java tests/PDB663Test.java
java -cp out PDB663Test
java -Dpdb663.mode=dense -cp out PDB663Test
```

Tests enumerate all valid partial permutations, check ranking, test streaming conversion
and duplicate rejection, and compare incremental updates against recomputed Manhattan
distances using synthetic tables. These tests do not validate the original PDB's
optimality or benchmark the real solver. Run the full CSV verification above to validate
the migration before deleting the originals.

The 555 solver and its original generator are unchanged.
