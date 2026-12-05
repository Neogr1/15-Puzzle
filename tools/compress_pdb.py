#!/usr/bin/env python3
"""Lossless per-chunk PDB compression. Requires numpy; zstd is optional."""
import argparse
import bz2
import gzip
import hashlib
import lzma
import shutil
import subprocess
from pathlib import Path
import numpy as np

CHUNK = 1 << 26
BATCH = 1 << 18
SELECT = np.zeros((65536, 16), dtype=np.uint8)
for mask in range(65536):
    available = [p for p in range(16) if not (mask >> p) & 1]
    SELECT[mask, :len(available)] = available
MD = np.array([[abs(a//4-b//4)+abs(a%4-b%4) for b in range(16)]
               for a in range(16)], dtype=np.uint8)

def manhattan(tiles, start, count):
    result = np.empty(count, dtype=np.uint8)
    k = len(tiles)
    for off in range(0, count, BATCH):
        length = min(BATCH, count-off)
        ranks = np.arange(start+off, start+off+length, dtype=np.uint32)
        digits = []
        for i in range(k-1, -1, -1):
            base = 16-i
            digits.append((ranks % base).astype(np.uint8))
            ranks //= base
        used = np.zeros(length, dtype=np.uint16)
        distance = np.zeros(length, dtype=np.uint8)
        for tile, digit in zip(tiles, reversed(digits)):
            pos = SELECT[used, digit]
            distance += MD[tile, pos]
            used |= np.left_shift(np.uint16(1), pos.astype(np.uint16))
        result[off:off+length] = distance
    return result

def encode(values, layout, width):
    if layout == "byte":
        return values.tobytes()
    if layout == "planes":
        return b"".join(np.packbits((values >> bit) & 1, bitorder="little").tobytes()
                        for bit in range(width))
    if layout == "packed":
        return b"".join(np.packbits(
            ((values[off:off+BATCH, None] >> np.arange(width, dtype=np.uint8)) & 1)
            .reshape(-1), bitorder="little").tobytes()
            for off in range(0, len(values), BATCH))
    raise ValueError(layout)

def decode(data, count, layout, width):
    if layout == "byte":
        if len(data) != count:
            raise ValueError("bad byte length")
        return np.frombuffer(data, dtype=np.uint8)
    if layout == "planes":
        stride = (count+7)//8
        if len(data) != stride*width:
            raise ValueError("bad plane length")
        result = np.zeros(count, dtype=np.uint8)
        for bit in range(width):
            result |= np.unpackbits(np.frombuffer(data, dtype=np.uint8,
                                      count=stride, offset=bit*stride),
                                      count=count, bitorder="little") << bit
        return result
    if layout == "packed":
        if len(data) != (count*width+7)//8:
            raise ValueError("bad packed length")
        result = np.empty(count, dtype=np.uint8)
        for off in range(0, count, BATCH):
            n = min(BATCH, count-off)
            bits = np.unpackbits(np.frombuffer(data, dtype=np.uint8,
                                 count=(n*width+7)//8, offset=off*width//8),
                                 count=n*width, bitorder="little").reshape(n,width)
            result[off:off+n] = np.sum(bits << np.arange(width,dtype=np.uint8),axis=1)
        return result
    raise ValueError(layout)

def compress(data, codec):
    if codec == "gz":
        return gzip.compress(data, compresslevel=9, mtime=0)
    if codec == "bz2":
        return bz2.compress(data, compresslevel=9)
    if codec == "xz":
        return lzma.compress(data, preset=9 | lzma.PRESET_EXTREME)
    if codec == "zst":
        return subprocess.run(["zstd","-q","-19","--long=26","-c"],
                              input=data, stdout=subprocess.PIPE,check=True).stdout
    raise ValueError(codec)

def decompress(data, codec):
    if codec == "gz":
        return gzip.decompress(data)
    if codec == "bz2":
        return bz2.decompress(data)
    if codec == "xz":
        return lzma.decompress(data)
    if codec == "zst":
        return subprocess.run(["zstd","-q","-d","-c"],input=data,
                              stdout=subprocess.PIPE,check=True).stdout
    raise ValueError(codec)

def parse_name(path):
    pieces = path.name.split(".")
    if len(pieces) not in (3,4) or pieces[1] != "ranked" or pieces[-1] != "bin":
        raise ValueError(f"not a ranked binary: {path}")
    tiles = [int(t) for t in pieces[0].split("_")]
    start = int(pieces[2])*CHUNK if len(pieces)==4 else 0
    return tiles,start

def archive(path, codecs):
    raw = path.read_bytes()
    values = np.frombuffer(raw,dtype=np.uint8)
    tiles,start = parse_name(path)
    md = manhattan(tiles,start,len(values))
    delta = values.astype(np.int16)-md
    valid_md = bool(np.all(delta >= 0) and np.all((delta & 1)==0))
    variants = [("abs",values)]
    if valid_md:
        residual = (delta//2).astype(np.uint8)
        variants.append(("md",residual))
        print(f"{path.name}: MD residual maximum={int(residual.max())}",flush=True)
    else:
        print(f"{path.name}: MD parity/range check failed; preserving absolute distances",flush=True)
    best = None
    # Compare exact output sizes, including metadata. Byte, fixed-width and
    # bit-plane layouts give the entropy codecs different local correlations.
    for transform, v in variants:
        width = max(1,int(v.max()).bit_length())
        for layout in ("byte","packed","planes"):
            w = 8 if layout=="byte" else width
            encoded = encode(v,layout,w)
            for codec in codecs:
                packed = compress(encoded,codec)
                meta = f"PDBZ1 {transform} {layout} {w} {codec} {len(raw)} {hashlib.sha256(raw).hexdigest()}\n"
                size = len(packed)+len(meta.encode("ascii"))
                print(f"  {transform}/{layout}/{w}/{codec}: {size:,}",flush=True)
                if best is None or size < best[0]:
                    best = (size,meta,packed,transform,layout,w,codec)
    size,meta,payload,transform,layout,width,codec = best
    restored = decode(decompress(payload,codec),len(values),layout,width)
    if transform=="md":
        restored = md.astype(np.uint16)+2*restored.astype(np.uint16)
    if not np.array_equal(restored,values):
        raise RuntimeError(f"round-trip mismatch: {path}")
    meta_path = Path(str(path)+".pdbmeta")
    payload_path = Path(str(path)+".pdb."+codec)
    tmp = Path(str(payload_path)+".tmp")
    tmp.write_bytes(payload)
    tmp.replace(payload_path)
    tmp = Path(str(meta_path)+".tmp")
    tmp.write_text(meta,encoding="ascii")
    tmp.replace(meta_path)
    for old_codec in ("gz","bz2","xz","zst"):
        old = Path(str(path)+".pdb."+old_codec)
        if old != payload_path:
            old.unlink(missing_ok=True)
    print(f"WINNER {path.name}: {len(raw):,} -> {size:,} bytes ({size/len(raw):.2%}) [{transform}/{layout}/{width}/{codec}]",flush=True)
    return len(raw),size

def main():
    parser=argparse.ArgumentParser()
    parser.add_argument("paths",nargs="+",type=Path)
    parser.add_argument("--codecs",default="gz,bz2,xz,zst")
    args=parser.parse_args()
    codecs=args.codecs.split(",")
    if "zst" in codecs and not shutil.which("zstd"):
        codecs.remove("zst")
        print("zstd unavailable; comparing other codecs",flush=True)
    if not codecs or any(c not in ("gz","bz2","xz","zst") for c in codecs):
        parser.error("invalid codecs")
    totals=[archive(p,codecs) for p in args.paths]
    print(f"TOTAL: {sum(x[0] for x in totals):,} -> {sum(x[1] for x in totals):,} bytes",flush=True)
if __name__=="__main__":
    main()
