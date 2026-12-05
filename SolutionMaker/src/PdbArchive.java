import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.Locale;
import java.util.zip.GZIPInputStream;

/** Reads the smallest lossless PDB archive selected by tools/compress_pdb.py. */
public final class PdbArchive {
    private PdbArchive() {}

    private static Path suffix(Path path, String s) {
        return Paths.get(path.toString() + s);
    }

    public static boolean exists(Path raw) {
        return Files.isRegularFile(suffix(raw, ".pdbmeta"));
    }

    public static byte[] read(Path raw, int[] tiles, int start, int count) throws IOException {
        if (!exists(raw)) {
            byte[] data = Files.readAllBytes(raw);
            if (data.length != count) throw new IOException("Wrong raw PDB length: " + raw);
            return data;
        }
        String[] header = Files.readString(suffix(raw, ".pdbmeta")).trim().split("\\s+");
        if (header.length != 7 || !header[0].equals("PDBZ1")) throw new IOException("Invalid archive header: " + raw);
        String transform = header[1], layout = header[2], codec = header[4];
        int width, storedCount;
        try {
            width = Integer.parseInt(header[3]);
            storedCount = Integer.parseInt(header[5]);
        } catch (NumberFormatException e) { throw new IOException("Invalid archive dimensions", e); }
        if (storedCount != count || width < 1 || width > 8 ||
            (!transform.equals("abs") && !transform.equals("md"))) throw new IOException("Invalid archive metadata: " + raw);
        int stride = (count + 7) / 8;
        int encodedSize;
        switch (layout) {
            case "byte":
                if (width != 8) throw new IOException("Byte layout requires width 8");
                encodedSize = count;
                break;
            case "packed": encodedSize = (int)(((long) count * width + 7) / 8); break;
            case "planes": encodedSize = stride * width; break;
            default: throw new IOException("Unsupported layout " + layout);
        }
        byte[] encoded = decompress(suffix(raw, ".pdb." + codec), codec, encodedSize);
        byte[] result;
        if (layout.equals("byte") && transform.equals("abs")) result = encoded;
        else {
            result = new byte[count];
            if (transform.equals("md")) {
                int[] blocks = new int[tiles.length + 1];
                blocks[tiles.length] = 1;
                for (int i = tiles.length - 1; i >= 0; i--) blocks[i] = blocks[i+1] * (16-i);
                if (start < 0 || (long) start + count > blocks[0]) throw new IOException("Rank range outside PDB");
                restoreMd(tiles, blocks, 0, 0, 0, 0, start, start+count,
                          encoded, layout, width, stride, result);
            } else {
                for (int i = 0; i < count; i++)
                    result[i] = (byte) value(encoded, layout, width, stride, i);
            }
        }
        if (!hash(result).equalsIgnoreCase(header[6])) throw new IOException("PDB checksum mismatch: " + raw);
        return result;
    }

    // Enumerate only the lexicographic rank interval of this chunk. The MD
    // calculation is accumulated across prefixes instead of unranking each entry.
    private static void restoreMd(int[] tiles, int[] blocks, int depth, int used, int base,
                                  int md, int start, int end, byte[] encoded, String layout,
                                  int width, int stride, byte[] result) throws IOException {
        if (base >= end || base + blocks[depth] <= start) return;
        if (depth == tiles.length) {
            int i = base - start;
            int distance = md + 2 * value(encoded, layout, width, stride, i);
            if (distance > 255) throw new IOException("Invalid restored distance");
            result[i] = (byte) distance;
            return;
        }
        int rank = base;
        int block = blocks[depth+1], tile = tiles[depth];
        for (int p=0;p<16;p++) {
            if ((used & (1 << p)) != 0) continue;
            if (rank >= end) break;
            if (rank + block > start) {
                int d = Math.abs(tile/4-p/4) + Math.abs(tile%4-p%4);
                restoreMd(tiles, blocks, depth+1, used | (1 << p), rank, md+d,
                          start, end, encoded, layout, width, stride, result);
            }
            rank += block;
        }
    }

    private static int value(byte[] data, String layout, int width, int stride, int i) {
        if (layout.equals("byte")) return data[i] & 255;
        if (layout.equals("planes")) {
            int v=0;
            for(int b=0;b<width;b++) v |= ((data[b*stride+(i>>>3)] >>> (i&7)) & 1) << b;
            return v;
        }
        long bit = (long)i * width;
        int at = (int)(bit >>> 3), shift = (int)(bit & 7);
        int v = (data[at] & 255) >>> shift;
        if (shift + width > 8) v |= (data[at+1] & 255) << (8-shift);
        return v & ((1<<width)-1);
    }

    private static byte[] decompress(Path payload, String codec, int size) throws IOException {
        if (codec.equals("gz")) {
            try (InputStream in = new GZIPInputStream(Files.newInputStream(payload))) {
                return readExact(in,size);
            }
        }
        String command;
        switch(codec) {
            case "xz": command="xz"; break;
            case "bz2": command="bzip2"; break;
            case "zst": command="zstd"; break;
            default: throw new IOException("Unsupported PDB codec " + codec);
        }
        Process process;
        try {
            process = new ProcessBuilder(command, "-d", "-c", payload.toAbsolutePath().toString())
                    .redirectError(ProcessBuilder.Redirect.INHERIT).start();
        } catch (IOException e) {
            // Python standard library is a portable fallback for XZ/BZip2.
            if (codec.equals("zst")) throw new IOException("Install zstd and add it to PATH",e);
            String module=codec.equals("xz")?"lzma":"bz2";
            String script="import "+module+",sys,shutil; f="+module+".open(sys.argv[1],'rb'); shutil.copyfileobj(f,sys.stdout.buffer)";
            try {
                process = new ProcessBuilder("python3","-c",script,payload.toAbsolutePath().toString())
                        .redirectError(ProcessBuilder.Redirect.INHERIT).start();
            } catch(IOException missing) {
                process = new ProcessBuilder("python","-c",script,payload.toAbsolutePath().toString())
                        .redirectError(ProcessBuilder.Redirect.INHERIT).start();
            }
        }
        try (InputStream in = process.getInputStream()) {
            byte[] data = readExact(in,size);
            try {
                if (process.waitFor()!=0) throw new IOException("Decompression failed: "+payload);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("Decompression interrupted",e);
            }
            return data;
        } finally { if(process.isAlive()) process.destroyForcibly(); }
    }

    private static byte[] readExact(InputStream in,int size) throws IOException {
        byte[] data=in.readNBytes(size);
        if(data.length!=size || in.read()!=-1) throw new IOException("Incorrect decompressed PDB size");
        return data;
    }

    private static String hash(byte[] data) {
        try {
            byte[] hash=MessageDigest.getInstance("SHA-256").digest(data);
            StringBuilder s=new StringBuilder(64);
            for(byte b:hash) s.append(String.format(Locale.ROOT,"%02x",b&255));
            return s.toString();
        } catch(NoSuchAlgorithmException e) { throw new AssertionError(e); }
    }

    /** Compare each restored archive against its raw original. */
    public static void main(String[] args) throws IOException {
        if(args.length==0) throw new IllegalArgumentException("Usage: PdbArchive ranked-file...");
        for(String arg:args) {
            Path raw=Paths.get(arg);
            String[] name=raw.getFileName().toString().split("\\.");
            int[] tiles=Arrays.stream(name[0].split("_")).mapToInt(Integer::parseInt).toArray();
            int start=name.length==4?Integer.parseInt(name[2])*(1<<26):0;
            byte[] original=Files.readAllBytes(raw);
            if(!exists(raw)||!Arrays.equals(original,read(raw,tiles,start,original.length)))
                throw new IOException("Round trip failed: "+raw);
            System.out.println("Verified "+raw);
        }
    }
}
