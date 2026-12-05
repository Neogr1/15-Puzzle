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

## Maximum lossless disk compression

The table above lists uncompressed runtime array sizes, not archive sizes.
Each ranked binary or 64 MiB chunk is compressed independently. The compressor
compares absolute distances and, when valid, the exact Manhattan residual
`(distance - MD) / 2`, using byte, minimum-width packed and bit-plane layouts.
It tests Gzip level 9, BZip2 level 9, XZ level 9 extreme, and Zstandard level 19
with a long window when available, then retains the smallest tested file
(including metadata). The original distances are checked byte-for-byte by
Python and Java before replacement. No heuristic strength is sacrificed.
The exact compressed size depends on the actual patterns.

```sh
python -m pip install numpy
python tools/compress_pdb.py db/663/*.ranked.bin
javac Solver/src/*.java
java -cp Solver/src PdbArchive db/663/*.ranked.bin
```

The `*.pdbmeta` and matching `*.pdb.gz|bz2|xz|zst` files constitute the archive;
keep both. The Java solvers automatically detect them and reconstruct the
original byte arrays in memory once, validating SHA-256. Gzip is supported by
Java itself; XZ/BZip2 use the corresponding command-line tool or Python 3;
Zstandard requires `zstd` on PATH. Dense 663 mode can also expand ranked archives
without the original CSV. Compression optimizes disk/download size rather
than runtime RAM. Existing raw binaries remain supported.

The 663 compression workflow replaces raw files on main only after round-trip
verification. The 87 generation workflow publishes compressed chunks, not raw
binaries. The compressed format is chosen empirically, not claimed to be the
theoretical minimum.

## 663 CSV migration (historical)

```sh
java -cp Solver/src PDB663
```

This converts the original CSVs into ranked binaries if the files are absent,
rejecting incomplete or duplicate data. The original migration converted and committed the three binaries, and removed the CSVs from the current main tree. Old CSVs remain recoverable
from Git history. The binary loader then needs no CSV files.
If original CSVs are available, `java -cp Solver/src PDB663 --verify`
compares all entries. Dense mode can now load the ranked archive and expand it automatically.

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
The manually triggered **Generate and compress 8-7 pattern database** workflow builds the
groups independently, compresses them and uploads the archives. Extract both artifacts into
`db/87` before solving. The large generated 87 binaries are not committed by default.

## 663 tests

```sh
javac -d out Solver/src/PatternDatabase.java Solver/src/PdbArchive.java Solver/src/PDB663.java tests/PDB663Test.java
java -cp out PDB663Test
java -Dpdb663.mode=dense -cp out PDB663Test
```

These exercise ranking, conversion, duplicate rejection, incremental updates, and
shared lookup tables using synthetic inputs. The 555 solver is unchanged.
