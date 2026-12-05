import java.io.*;
import java.nio.file.*;
import java.util.*;

public class PDB663Test {
    static final int[][] GROUPS = {{0,1,2,3,4,5},{8,9,10,12,13,14},{6,7,11}};
    static final String[] NAMES = {"0_1_2_3_4_5","8_9_10_12_13_14","6_7_11"};
    static int md(int a,int b){return Math.abs(a/4-b/4)+Math.abs(a%4-b%4);}
    static int fill(int[] group,int i,int used,int packed,int distance,byte[] data,boolean ranked,int count) {
        if(i==group.length){
            int r=PDB663.rank(packed,i);
            if(r!=count) throw new AssertionError("rank " + r + " != " + count);
            data[ranked?r:packed]=(byte)distance;
            return count+1;
        }
        for(int p=0;p<16;p++) if((used&(1<<p))==0)
            count=fill(group,i+1,used|(1<<p),(packed<<4)|p,distance+md(p,group[i]),data,ranked,count);
        return count;
    }
    public static void main(String[] args)throws Exception{
        Path dir=Files.createTempDirectory("pdb663-test");
        boolean ranked=!"dense".equals(System.getProperty("pdb663.mode"));
        try {
            for(int g=0;g<3;g++){
                int k=GROUPS[g].length;
                byte[] data=new byte[PDB663.entries(k,ranked)];
                Arrays.fill(data,(byte)255);
                if(fill(GROUPS[g],0,0,0,0,data,ranked,0)!=PDB663.entries(k,true))throw new AssertionError();
                Files.write(dir.resolve(NAMES[g]+(ranked?".ranked.bin":".dense.bin")),data);
            }
            Path csv=dir.resolve("test.csv");
            try(BufferedWriter w=Files.newBufferedWriter(csv)){
                w.write("6,7,11,distance\n");
                for(int a=0;a<16;a++)for(int b=0;b<16;b++)for(int c=0;c<16;c++)if(a!=b&&a!=c&&b!=c)
                    w.write(a+","+b+","+c+","+(md(a,6)+md(b,7)+md(c,11))+"\n");
            }
            if(!Arrays.equals(PDB663.convert(csv,3,ranked),Files.readAllBytes(dir.resolve(NAMES[2]+(ranked?".ranked.bin":".dense.bin")))))throw new AssertionError("CSV mismatch");
            Files.writeString(csv,"a,b,c,d\n0,1,2,3\n0,1,2,4\n");
            try{PDB663.convert(csv,3,ranked);throw new AssertionError("duplicate accepted");}catch(IOException expected){}
            System.setProperty("pdb663.dir",dir.toString());
            PDB663 a=new PDB663(),b=new PDB663();
            int[] board=new int[16];for(int i=0;i<16;i++)board[i]=i;
            a.initPDB_ID(board);b.initPDB_ID(board);
            Random random=new Random(42);int blank=15;
            for(int j=0;j<100000;j++){
                int d=new int[]{-4,-1,1,4}[random.nextInt(4)];int p=blank+d;
                if(p<0||p>=16||Math.abs(d)==1&&p/4!=blank/4)continue;
                int tile=board[p];a.updatePDB_ID(tile,-d);board[blank]=tile;board[p]=15;blank=p;
                int want=0;for(int i=0;i<16;i++)if(board[i]!=15)want+=md(i,board[i]);
                if(a.getPDB_Distance()!=want||b.getPDB_Distance()!=0)throw new AssertionError("incremental/shared mismatch");
                b.initPDB_ID(board);if(b.getPDB_Distance()!=want)throw new AssertionError("reset mismatch");
                int[] goal=new int[16];for(int i=0;i<16;i++)goal[i]=i;b.initPDB_ID(goal);
            }
            System.out.println("PASS: exhaustive rank, CSV conversion, duplicate rejection, incremental updates, shared tables ("+(ranked?"ranked":"dense")+")");
        } finally {try(var files=Files.list(dir)){for(Path p:(Iterable<Path>)files::iterator)Files.delete(p);}Files.delete(dir);}
    }
}
