# 15-Puzzle

## Pattern databases

The optimal IDA* solvers use disjoint additive patterns. A tracked tile move costs 1;
other tile moves cost 0. Blank position is not stored in the final distance array.
All positions are zero-based; tile 15 is the blank.

| Mode | Group sizes | Binary bytes | MiB |
| --- | --- | ---: | ---: |
| 663 ranked (default) | 6+6+3 | 11,534,880 | 11.00 |
| 663 dense (optional) | 6+6+3 | 33,558,528 | 32.00 |
| 87 ranked | 8+7 | 576,576,000 | 549.87 |

Ranking stores only distinct tile positions. Each distance occupies one unsigned byte.
Both solvers keep packed incremental IDs and recompute only the moved tile's group.
87 also evaluates the diagonally reflected puzzle and uses the maximum of the two
additive sums (disable with `-Dpdb87.symmetry=false`). This is admissible and needs
no extra PDB data. The chosen compact 8/7 partition is not claimed to be globally
best across all possible partitions.

## Build and run (JDK 11+)

From the repository root:

```sh
javac Solver/src/*.java
java -cp Solver/src Main
```

Select solver 4 for 663 or 5 for 87. The SolutionMaker defaults to 663; pass
`-Dpdb.mode=87` to select 87. For 87 use a JVM heap of at least 1 GiB
(e.g. `java -Xmx1g -cp Solver/src Main`).
The loader searches parent directories for the corresponding db directory.
Set `-Dpdb663.dir=/path/to/db/663` or `-Dpdb87.dir=/path/to/db/87` to override.

## 663 CSV migration

```sh
java -cp Solver/src PDB663
```

This converts the original CSVs into ranked binaries if the files are absent,
rejecting incomplete or duplicate data. The GitHub Actions workflow
**Materialize ranked 663 database** converts, commits the three binaries,
and removes the CSVs from the current main tree. Old CSVs remain recoverable
from Git history. The binary loader then needs no CSV files.
If original CSVs are available, `java -cp Solver/src PDB663 --verify`
compares all entries. To regenerate dense mode after CSV removal, restore
the old CSVs from history and run `java -Dpdb663.mode=dense -cp Solver/src PDB663`.

## Generate fresh exact PDBs (C++17)

```sh
g++ -O3 -std=c++17 tools/generate_pdb.cpp -o generate_pdb
./generate_pdb 663 db/663
./generate_pdb 87 db/87
```

The generator runs BFS on states consisting of a partial permutation and a
connected component of blank positions. Zero-cost moves are collapsed into
one component; each edge moves one tracked tile and costs one. The first
discovery of a permutation is its minimum distance over blank positions.
The generator stops once every partial permutation has a recorded value.
An optional group index (0-based) builds only that group.

87 output is split into 64 MiB chunks to stay below GitHub's per-file limit.
The 8-tile group alone has 518,918,400 entries. Generation requires significantly
more RAM and CPU time than solving (visited masks, distances, and BFS frontiers);
the full 87 generation and its performance have not been benchmarked here.
The manually triggered **Generate 8-7 pattern database** workflow builds the
groups independently and uploads artifacts. Extract both artifacts into
`db/87` before solving. The large generated 87 binaries are not committed by default.

## 663 tests

```sh
javac -d out Solver/src/PatternDatabase.java Solver/src/PDB663.java tests/PDB663Test.java
java -cp out PDB663Test
java -Dpdb663.mode=dense -cp out PDB663Test
```

These exercise ranking, conversion, duplicate rejection, incremental updates, and
shared lookup tables using synthetic inputs. The 555 solver is unchanged.
