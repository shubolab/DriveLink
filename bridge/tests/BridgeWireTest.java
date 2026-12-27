package io.shubolab.bridge;

import java.io.*;
import java.nio.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;

/** Pure JVM DLB1 loopback. No device, network socket or media capture. */
public final class BridgeWireTest {
    static int checks, groups;
    static void check(boolean ok, String what) {
        checks++;
        if (!ok) throw new AssertionError(what);
    }
    static void same(byte[] expected, byte[] got, String label) {
        check(Arrays.equals(expected, got), label + " expected " + expected.length + " bytes, got " + (got==null?"null":got.length));
    }
    static void passed(String name) { groups++; System.out.println("OK " + name); }
    static byte[] b(int... values) {
        byte[] r = new byte[values.length];
        for (int i=0; i<values.length; i++) r[i]=(byte) values[i];
        return r;
    }
    static byte[] cat(byte[]... chunks) {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        for (byte[] s: chunks) buf.write(s,0,s.length);
        return buf.toByteArray();
    }
    static final byte[] START=b(0,0,0,1), SHORT=b(0,0,1);
    static final byte[] SPS=b(0x67,0x42,0xc0,0x1e,0x9d), PPS=b(0x68,0xce,0x3c,0x80);
    static final byte[] IDR=b(0x65,0x88,0x84), P=b(0x41,0x9a,0x20);
    static byte[] avcc(byte[] data) { return ByteBuffer.allocate(4+data.length).putInt(data.length).put(data).array(); }
    static byte[] body(int type,int stream,long ts,byte[] payload) {
        return ByteBuffer.allocate(24+payload.length).putInt(0x444c4231).put((byte)type)
            .put((byte)0).putShort((short)stream).putInt(42).putLong(ts).putInt(payload.length).put(payload).array();
    }
    static byte[] touch(int action,int x,int y) {
        return body(7,0,300,ByteBuffer.allocate(12).putInt(action).putInt(x).putInt(y).array());
    }
    static byte[] sound(int rate,int channels,byte[] raw) {
        return ByteBuffer.allocate(8+raw.length).putInt(rate).putShort((short)channels).putShort((short)0).put(raw).array();
    }
    // Reads never cross writes, and return no more than two bytes even if the receiver asks for more.
    static final class Chunks extends InputStream {
        final BlockingQueue<byte[]> queue = new LinkedBlockingQueue<>();
        byte[] current;
        int off;
        volatile boolean done;
        void feed(byte[] bytes) {queue.add(bytes);}
        @Override public int read() throws IOException {
            byte[] single=new byte[1];
            return read(single,0,1)==-1 ? -1 : single[0]&255;
        }
        @Override public int read(byte[] b,int pos,int n) throws IOException {
            if(n==0) return 0;
            if(done) return -1;
            if(current==null || off==current.length) {
                try {current=queue.poll(5, TimeUnit.SECONDS);} catch(InterruptedException e){throw new InterruptedIOException();}
                off=0;
                if(current==null) throw new IOException("timeout waiting for test input");
                if(current.length==0) {done=true;return -1;}
            }
            int count=Math.min(2,Math.min(n,current.length-off));
            System.arraycopy(current,off,b,pos,count);
            off+=count;
            return count;
        }
        @Override public void close(){queue.offer(new byte[0]);}
    }
    static final class Sink extends ByteArrayOutputStream {
        final BlockingQueue<byte[]> packets = new LinkedBlockingQueue<>();
        @Override public synchronized void flush() {
            if(size()>0) {packets.add(toByteArray());reset();}
        }
    }
    static final class Frame {
        final long ts;
        final byte[] data;
        Frame(byte[] raw,int kind,int flags,int stream,int seq) {
            ByteBuffer p=ByteBuffer.wrap(raw).order(ByteOrder.BIG_ENDIAN);
            check(p.remaining()>=24,"DLB1 complete header");
            check(p.getInt()==0x444c4231,"DLB1 magic");
            int got=p.get()&255;
            check(got==kind,"unexpected kind "+got+" expected "+kind);
            check((p.get()&255)==flags,"flags");
            check((p.getShort()&65535)==stream,"stream id");
            check(p.getInt()==seq,"output sequence");
            ts=p.getLong();
            int n=p.getInt();
            check(n==p.remaining(),"header payload length");
            data=new byte[n];
            p.get(data);
        }
    }
    static final class Signals implements BridgeWire.Events {
        final List<String> touches=new CopyOnWriteArrayList<>();
        @Override public void touch(int a,int x,int y) {touches.add(a+"/"+x+"/"+y);}
        volatile int refreshes;
        @Override public void refreshVideo(){refreshes++;}
        @Override public void status(String msg) {}
    }
    static final class Pair implements AutoCloseable {
        final Chunks in=new Chunks();
        final Sink out=new Sink();
        final Thread reader;
        final BridgeWire wire;
        volatile Throwable error;
        int seq;
        Pair(BridgeWire wire){
            this.wire=wire;
            reader=new Thread(()->{
                try {wire.serve(in,out,"test");}
                catch(EOFException normal){}
                catch(Throwable t){error=t;}
            });
            reader.setDaemon(true);reader.start();
        }
        Frame next(int type,int flags,int stream) throws Exception {
            byte[] raw=out.packets.poll(2500,TimeUnit.MILLISECONDS);
            check(raw!=null,"missing output type "+type+" after #"+seq+", error "+error);
            return new Frame(raw,type,flags,stream,seq++);
        }
        void meta(int w,int h) throws Exception {
            String s=new String(next(1,0,0).data,StandardCharsets.UTF_8);
            check(s.contains("\"version\":1")&&s.contains("\"codec\":\"h264\"")
                &&s.contains("\"width\":"+w)&&s.contains("\"height\":"+h),"metadata "+s);
        }
        void ping() throws Exception {
            byte[] payload=b(0,255,7,0,9,6,11,161,1,2);
            long ts=0x1122334455667788L;
            byte[] req=body(5,0xcafe,ts,payload);
            in.feed(Arrays.copyOfRange(req,0,13));
            in.feed(Arrays.copyOfRange(req,13,req.length));
            Frame p=next(6,0,0xcafe);
            same(payload,p.data,"pong bytes");
            check(p.ts==ts,"pong must echo client timestamp");
        }
        @Override public void close() throws Exception {
            in.close();
            reader.join(2000);
            check(!reader.isAlive(),"serve must stop on EOF");
            if(error!=null)throw new AssertionError("serve",error);
        }
    }
    static void avcFraming() {
        byte[] bare=IDR.clone();
        byte[] annex=cat(START,IDR);
        byte[] avcc=cat(avcc(SPS),avcc(PPS),avcc(IDR));
        same(annex,BridgeWire.annex(bare,bare.length),"raw NAL");
        same(cat(SHORT,SPS),BridgeWire.annex(cat(SHORT,SPS),SHORT.length+SPS.length),"3-byte Annex-B");
        same(annex,BridgeWire.annex(cat(annex,b(0x22)),annex.length),"ignore trailing bytes");
        same(cat(START,SPS,START,PPS,START,IDR),BridgeWire.annex(avcc,avcc.length),"multi-NAL AVCC");
        check(BridgeWire.annex(b(0xff,0,1),3)==null,"bad NAL");
        check(BridgeWire.annex(bare,0)==null,"empty video rejected");
        check(BridgeWire.annex(bare,bare.length+1)==null,"over-read rejected");
        passed("raw NAL / Annex-B / AVCC framing and bounds");
    }
    static byte[] paddedIdr(int length) {
        byte[] unit=Arrays.copyOf(IDR,length);
        Arrays.fill(unit,IDR.length,length,(byte)0x22);
        return unit;
    }
    static void ambiguousLengths() throws Exception {
        // Big-endian lengths 256..511 begin with the short Annex-B start code.
        byte[] key=paddedIdr(300);
        byte[] pair=cat(avcc(key),avcc(P));
        byte[] expected=cat(START,key,START,P);
        same(expected,BridgeWire.annex(pair,pair.length),"AVCC length 300 with trailing NAL");
        for(int n=255;n<=512;n++){
            byte[] unit=paddedIdr(n);
            byte[] packed=cat(avcc(unit),avcc(P));
            byte[] snapshot=packed.clone();
            same(cat(START,unit),BridgeWire.annex(packed,n+4),"AVCC length "+n+" limited to first NAL");
            same(cat(START,unit,START,P),BridgeWire.annex(packed,packed.length),"AVCC multiple NALs length "+n);
            same(snapshot,packed,"SDK buffer unchanged length "+n);
        }
        // 00 00 01 65 could mean 357 bytes, but 0x88 is not a valid NAL header.
        byte[] shortIdr=cat(SHORT,paddedIdr(358));
        same(shortIdr,BridgeWire.annex(shortIdr,shortIdr.length),"short Annex-B with matching apparent length");
        for(byte[] tail:new byte[][]{b(0,0),b(0,0,0,2,0x41),avcc(b(0)),avcc(b(0x98)),avcc(b(0x78))}){
            byte[] partial=cat(avcc(key),tail);
            same(partial,BridgeWire.annex(partial,partial.length),"failed AVCC parse preserves original start codes");
        }
        BridgeWire wire=new BridgeWire(new Signals());
        try(Pair link=new Pair(wire)){
            link.meta(1280,720);
            wire.video(pair,pair.length,1000);
            same(expected,link.next(2,1,0).data,"ambiguous first IDR released");
            wire.video(P,P.length,2000);
            same(cat(START,P),link.next(2,0,0).data,"following delta released");
        }finally{wire.close();}
        passed("AVCC 256..511, Annex-B fallback and first IDR release");
    }
    static void loop() throws Exception {
        Signals signals=new Signals();
        BridgeWire w=new BridgeWire(signals);
        try(Pair link=new Pair(w)){
            link.meta(1280,720);
            w.format(924,1920);link.meta(924,1920);
            w.format(0,0);link.meta(924,1920);
            link.ping();
            passed("metadata, arbitrary read boundaries, ping / pong");
            w.video(P,P.length,1000);
            w.video(SPS,SPS.length,2000);
            w.video(PPS,PPS.length,3000);
            w.video(P,P.length,4000);
            link.ping(); // No deltas are released before the first IDR.
            w.video(IDR,IDR.length,5000);
            Frame cfg=link.next(2,2,0),key=link.next(2,1,0);
            same(cat(START,SPS,START,PPS),cfg.data,"config before key");
            same(cat(START,IDR),key.data,"first keyframe");
            check(key.ts==cfg.ts,"configuration and key PTS");
            w.video(P,P.length,38333);
            Frame delta=link.next(2,0,0);
            same(cat(START,P),delta.data,"delta after key");
            check(delta.ts-key.ts==33333L,"relative video PTS");
            passed("pre-IDR gate, cached SPS / PPS, first frame and PTS");
            try(Pair second=new Pair(w)){
                second.meta(924,1920);
                check(w.peers()==2,"two simultaneous receivers");
                w.video(P,P.length,71666);link.next(2,0,0);second.ping();
                w.video(IDR,IDR.length,104999);
                link.next(2,1,0);
                same(cfg.data,second.next(2,2,0).data,"cached config for a late joiner");
                same(key.data,second.next(2,1,0).data,"late joiner key");
            }
            check(w.peers()==1,"late joiner detached");
            w.reset();
            w.format(1280,720);link.meta(1280,720);
            w.video(P,P.length,200);link.ping();
            w.video(IDR,IDR.length,300);link.next(2,1,0);
            passed("late joining client, disconnect, cache reset");
            link.in.feed(cat(body(8,0,0,b(1)),body(8,0,0,b())));
            link.meta(1280,720);link.ping();
            check(signals.refreshes==1,"refresh control must have zero bytes");
            w.video(IDR,IDR.length,-12603580955L);
            Frame base=link.next(2,1,0);
            w.video(P,P.length,-12603556955L);
            check(link.next(2,0,0).ts-base.ts==24000,"signed source PTS is relative");
            passed("late-join refresh and negative PTS");
            // Dummy AAC-LC bytes: test framing only; never rendered.
            byte[] aac=b(0x11,0x22,0x33,0x44,0x55);
            byte[] header=b(0xff,0xf1,0x4c,0x80,1,0x9f,0xfc);
            byte[] adts=cat(header,aac);
            w.audio(2,"audio/mp4a-latm",48000,2,aac,aac.length);
            same(sound(48000,2,adts),link.next(3,1,2).data,"AAC-LC ADTS header");
            w.audio(3,"",16000,1,adts,adts.length);
            same(sound(48000,2,adts),link.next(3,1,3).data,"ADTS metadata and passthrough");
            byte[] pcm=b(5,0,253,255,0,0,0,0);
            w.audio(0x1234,"audio/raw",44100,2,pcm,pcm.length);
            same(sound(44100,2,pcm),link.next(3,0,0x1234).data,"PCM16LE passthrough");
            w.audio(7,"other",0,0,pcm,4);
            same(sound(0,0,Arrays.copyOf(pcm,4)),link.next(4,0,7).data,"unknown audio classified");
            passed("AAC wrapping, ADTS passthrough, PCM16LE and unknown audio");
            link.in.feed(cat(touch(2,20,10),touch(1,100,200),touch(0,-1,1),touch(0,0,1000001),touch(9,0,0),
                body(7,0,0,b(1)),touch(0,0,1000000),touch(2,500000,250000),touch(1,1000000,0),
                touch(0,1,2),touch(3,3,4),touch(2,0,0)));
            link.ping();
            check(signals.touches.equals(Arrays.asList("0/0/1000000","2/500000/250000","1/1000000/0","0/1/2","3/3/4")),"touch validation "+signals.touches);
            link.in.feed(touch(0,201,302));link.ping();
        } finally {w.close();}
        check(w.peers()==0,"closed peers");
        check(signals.touches.get(signals.touches.size()-1).equals("3/0/0"),"touch cancel on transport loss");
        passed("DOWN / MOVE / UP / CANCEL, invalid touch and input stream disconnect");
    }
    static void invalid() throws Exception {
        for(int bad=0;bad<3;bad++){
            BridgeWire w=new BridgeWire(new Signals());
            byte[] header=body(5,0,0,new byte[0]);
            if(bad==0)header[0]=0;
            else ByteBuffer.wrap(header).putInt(20,bad==1?-1:4097);
            try{
                w.serve(new ByteArrayInputStream(header),new ByteArrayOutputStream(),"bad");
                throw new AssertionError("invalid packet accepted");
            }catch(IOException expected){check(!(expected instanceof EOFException),"length or magic must be rejected before data read");}
            finally{w.close();}
            check(w.peers()==0,"no leaked peers after malformed input");
        }
        passed("bad command magic and lengths");
    }
    public static void main(String[] args) throws Exception {
        avcFraming();ambiguousLengths();loop();invalid();
        System.out.println("PASS "+groups+" groups, "+checks+" assertions");
    }
}
