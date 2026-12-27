package io.shubolab.bridge;

import java.io.*;
import java.nio.ByteBuffer;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;

/** DLB1 packets. Keep SDK producer independent of transport stalls. */
public final class BridgeWire {
    public interface Events { void status(String msg); void touch(int action,int x,int y); void refreshVideo(); }
    static final int MAGIC=0x444c4231, MAX=4*1024*1024;
    static final int[] HZ={96000,88200,64000,48000,44100,32000,24000,22050,16000,12000,11025,8000,7350};
    final Events events;
    final CopyOnWriteArrayList<Link> links=new CopyOnWriteArrayList<>();
    final AtomicLong videos=new AtomicLong(),audios=new AtomicLong(),sent=new AtomicLong(),dropped=new AtomicLong(),keys=new AtomicLong(),touches=new AtomicLong();
    volatile String audioInfo="等待声音",videoInfo="等待画面";
    volatile boolean closed;
    private byte[] sps,pps;
    private int width=1280,height=720;
    private long lastPts=Long.MIN_VALUE,firstPts,firstUs;
    private static long now(){return System.nanoTime()/1000;}
    public BridgeWire(Events e){events=e;}
    public int peers(){return links.size();}
    public synchronized void reset(){
        sps=pps=null;lastPts=Long.MIN_VALUE; audioInfo="等待声音";videoInfo="等待画面";
        for(Link l:links) l.reset();
    }
    public void close(){closed=true;for(Link l:links)l.stop();}
    public synchronized void format(int w,int h){
        if(w>0&&h>0){width=w;height=h;}
        for(Link l:links)l.meta();
    }
    private static int marker(byte[] b,int end,int i) {
        if(i+2>=end||b[i]!=0||b[i+1]!=0)return 0;
        if(b[i+2]==1)return 3;
        return i+3<end&&b[i+2]==0&&b[i+3]==1?4:0;
    }
    static byte[] annex(byte[] b,int n){
        if(n<=0||n>b.length||n>MAX-4) return null;
        int start=marker(b,n,0);
        if(start==4)return Arrays.copyOf(b,n);
        // AVCC lengths 256..511 also begin with 00 00 01. Prefer AVCC over a
        // short start code only when valid NALs account for the whole sample.
        if(n>=5&&b[0]==0){
            int i=0;
            byte[] out=null;
            while(i+4<n){
                int k=((b[i]&255)<<24)|((b[i+1]&255)<<16)|((b[i+2]&255)<<8)|(b[i+3]&255);
                if(k<=0||k>n-i-4)break;
                int h=b[i+4]&255;
                if((h&128)!=0||(h&31)==0||(h&31)>23)break;
                if(out==null)out=Arrays.copyOf(b,n);
                out[i]=out[i+1]=out[i+2]=0;out[i+3]=1;i+=4+k;
            }
            if(i==n)return out;
        }
        if(start==3)return Arrays.copyOf(b,n);
        if((b[0]&128)!=0||(b[0]&31)==0||(b[0]&31)>23)return null;
        byte[] out=new byte[n+4];out[3]=1;System.arraycopy(b,0,out,4,n);return out;
    }
    public synchronized void video(byte[] b,int n,long pts){
        byte[] a=annex(b,n);
        if(a==null){if(dropped.incrementAndGet()<3)events.status("Unsupported AVC framing length="+n);return;}
        int flags=0,pos=0,firstType=0;
        while(pos<a.length){
            int hdr=marker(a,a.length,pos);if(hdr==0||pos+hdr>=a.length)break;
            int t=a[pos+hdr]&31;
            if(firstType==0)firstType=t;
            int end=pos+hdr+1;
            while(end<a.length&&marker(a,a.length,end)==0)end++;
            if(t==7){sps=Arrays.copyOfRange(a,pos,end);flags|=2;}
            if(t==8){pps=Arrays.copyOfRange(a,pos,end);flags|=2;}
            if(t==5)flags|=1;
            pos=end;
        }
        if((flags&1)!=0)keys.incrementAndGet();
        long count=videos.incrementAndGet();
        long us=now();
        // Real sender PTS can be negative. Only the difference between samples matters.
        if(pts!=0 && pts!=Long.MIN_VALUE){
            if(lastPts==Long.MIN_VALUE||pts<lastPts||pts-lastPts>5000000){firstPts=pts;firstUs=us;}
            lastPts=pts;us=firstUs+(pts-firstPts);
        }
        if(count<=5||count%300==0)events.status("AVC #"+count+" bytes="+n+" nal="+firstType+" flags="+flags+" ptsUs="+pts+" SPS="+(sps!=null)+" PPS="+(pps!=null));
        videoInfo="H.264  "+width+" × "+height;
        Packet packet=new Packet(2,flags,0,us,a);
        for(Link l:links) l.frame(packet);
    }
    static int aacIndex(int rate){for(int i=0;i<HZ.length;i++)if(HZ[i]==rate)return i;return -1;}
    public void audio(int stream,String mime,int rate,int ch,byte[] b,int n) {
        if(n<=0||n>b.length||n>MAX-15)return;
        boolean adts=n>=7&&(b[0]&255)==255&&(b[1]&246)==240&&(((b[3]&3)<<11)|((b[4]&255)<<3)|((b[5]&224)>>5))==n;
        if(adts){
            int idx=(b[2]&60)>>2;
            if(idx<HZ.length)rate=HZ[idx];
            ch=((b[2]&1)<<2)|((b[3]&192)>>6);
        }
        boolean aac=adts||mime.contains("mp4a")||mime.contains("aac");
        boolean pcm=mime.contains("raw")||mime.contains("pcm");
        int idx=aacIndex(rate);
        boolean wrap=aac&&!adts&&ch>0&&ch<=2&&idx>=0&&n+7<8192;
        int type=adts||wrap||pcm?3:4;
        int size=n+(wrap?7:0);
        ByteBuffer frame=ByteBuffer.allocate(size+8);
        frame.putInt(rate).putShort((short)ch).putShort((short)0);
        if(wrap){
            // One raw AAC-LC access unit becomes one ADTS packet. No audio transcoding.
            frame.put((byte)255).put((byte)241).put((byte)(64|(idx<<2)|(ch>>2)))
                 .put((byte)((ch<<6)|(size>>11))).put((byte)(size>>3)).put((byte)((size<<5)|31)).put((byte)252);
        }
        frame.put(b,0,n);
        String info=(aac?"AAC":pcm?"PCM":"待识别")+"  "+rate+" Hz  ×"+ch;
        long count=audios.incrementAndGet();
        if(count<3||!info.equals(audioInfo)||count%600==0)events.status("Audio #"+count+" stream="+stream+" "+info+" bytes="+n+" adts="+adts+" wrap="+wrap);
        audioInfo=info;
        Packet packet=new Packet(type,aac?1:0,stream,now(),frame.array());
        for(Link l:links)l.offer(packet);
    }
    public void serve(InputStream in,OutputStream out,String name) throws IOException{
        Link l=new Link(in,out);
        synchronized(this){ if(closed||links.size()>=2)throw new IOException("busy");l.meta();links.add(l); }
        events.status(name+" connected");
        Thread t=new Thread(l::write,"DLB-"+name);
        t.setDaemon(true);t.start();
        try{l.read();}finally{links.remove(l);l.stop();events.status(name+" closed");}
    }
    private static final class Packet {
        final int type,flags,id;final long ts;final byte[] data;
        Packet(int t,int f,int i,long u,byte[] a){type=t;flags=f;id=i;ts=u;data=a;}
    }
    private final class Link{
        final DataInputStream in;final DataOutputStream out;final ArrayDeque<Packet> q=new ArrayDeque<>();
        boolean needKey=true,down;int bytes;
        volatile boolean done;
        Link(InputStream i,OutputStream o){in=new DataInputStream(i);out=new DataOutputStream(new BufferedOutputStream(o,16384));}
        void meta(){offer(new Packet(1,0,0,now(),("{\"version\":1,\"codec\":\"h264\",\"width\":"+width+",\"height\":"+height+"}").getBytes(java.nio.charset.StandardCharsets.UTF_8)));}
        synchronized void reset(){q.clear();bytes=0;needKey=true;}
        synchronized void frame(Packet p){
            if(done)return;
            if(needKey){
                if((p.flags&1)==0)return;
                if(sps!=null&&pps!=null){byte[] cfg=Arrays.copyOf(sps,sps.length+pps.length);System.arraycopy(pps,0,cfg,sps.length,pps.length);offer(new Packet(2,2,0,p.ts,cfg));}
                needKey=false;
            }
            offer(p);
        }
        synchronized void offer(Packet p){
            if(done)return;
            if(q.size()>=54||bytes+p.data.length>MAX){dropped.addAndGet(q.size()+1);reset();events.refreshVideo();return;}
            q.add(p);bytes+=p.data.length;notifyAll();
        }
        void write(){
            int seq=0;
            try{while(!done){
                Packet p;
                synchronized(this){while(!done&&q.isEmpty())wait();if(done)break;p=q.removeFirst();bytes-=p.data.length;}
                out.writeInt(MAGIC);out.writeByte(p.type);out.writeByte(p.flags);out.writeShort(p.id);
                out.writeInt(seq++);out.writeLong(p.ts);out.writeInt(p.data.length);out.write(p.data);out.flush();sent.incrementAndGet();
            }}catch(Exception e){if(!done)events.status("write "+e.getClass().getSimpleName());}finally{stop();}
        }
        void read() throws IOException{
            try{
                while(!done){
                    if(in.readInt()!=MAGIC)throw new IOException("magic");
                    int kind=in.readUnsignedByte();in.readUnsignedByte();int id=in.readUnsignedShort();
                    in.readInt();long ts=in.readLong();int n=in.readInt();
                    if(n<0||n>4096)throw new IOException("length");
                    byte[] data=new byte[n];in.readFully(data);
                    if(kind==5)offer(new Packet(6,0,id,ts,data));
                    if(kind==8&&n==0&&!done){meta();events.refreshVideo();continue;}
                    if(kind!=7||n!=12||done)continue;
                    ByteBuffer b=ByteBuffer.wrap(data);int a=b.getInt(),x=b.getInt(),y=b.getInt();
                    if(a<0||a>3||x<0||x>1000000||y<0||y>1000000)continue;
                    if(a!=0&&!down)continue;
                    down=a==0||a==2; touches.incrementAndGet();events.touch(a,x,y);
                }
            }finally{if(down)events.touch(3,0,0);}
        }
        void stop(){
            synchronized(this){if(done)return;done=true;notifyAll();}
            try{in.close();}catch(IOException ignored){}
        }
    }
}
