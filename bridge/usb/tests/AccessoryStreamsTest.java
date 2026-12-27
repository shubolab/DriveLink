package io.shubolab.bridge;

import java.io.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

public class AccessoryStreamsTest {
    public static void main(String[] args) throws Exception {
        List<byte[]> packets = new LinkedList<>();
        ByteArrayOutputStream expected = new ByteArrayOutputStream();
        Random rand = new Random(42);
        OutputStream fakeWrite = new OutputStream() {
            public void write(byte[] b, int off, int n) {
                if (n <= 0 || n > 16384 || (n != 16384 && n%64==0)) throw new AssertionError();
                packets.add(Arrays.copyOfRange(b,off,off+n));
            }
            public void write(int b) { packets.add(new byte[]{(byte)b}); }
        };
        // Model a gadget that drops the unread remainder of every transfer.
        InputStream fakeRead = new InputStream() {
            public int read(byte[] b,int off,int n) {
                if (packets.isEmpty()) return -1;
                byte[] bytes = packets.remove(0);
                int len=Math.min(n,bytes.length);
                System.arraycopy(bytes,0,b,off,len);
                return len;
            }
            public int read() { throw new AssertionError(); }
        };
        AtomicInteger closes=new AtomicInteger();
        OutputStream out = new AoaTransport.AccessoryOutput(fakeWrite,closes::incrementAndGet);
        InputStream in = new AoaTransport.AccessoryInput(fakeRead,closes::incrementAndGet);
        int[] sizes={0,1,7,24,64,512,16383,16384,16385,32768,1048576};
        for(int n:sizes) {
            byte[] src=new byte[n+7];
            rand.nextBytes(src);
            expected.write(src,4,n);
            out.write(src,4,n);
        }
        expected.write(255);out.write(255);out.flush();
        ByteArrayOutputStream actual=new ByteArrayOutputStream();
        byte[] small=new byte[89];
        for(int i=0; ; i++) {
            if (i%10 == 0) {
                int value=in.read();if(value<0)break;
                actual.write(value);
            } else {
                int got=in.read(small,3,36);
                if(got<0)break;
                actual.write(small,3,got);
            }
        }
        if(in.read() != -1 || in.read(small)!=-1 || in.read(small,0,0) != 0)throw new AssertionError("EOF");
        if(!Arrays.equals(expected.toByteArray(),actual.toByteArray()))throw new AssertionError("corruption");
        in.close();out.close();if(closes.get()!=2)throw new AssertionError("missing closes");
        System.out.println("AOA stream roundtrip PASS: "+actual.size()+" bytes");
    }
}
