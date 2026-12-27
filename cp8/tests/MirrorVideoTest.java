package io.shubolab.bridge;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PipedInputStream;
import java.io.PipedOutputStream;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/** JVM checks for geometry, codec headers, late joins and the transition to a new IDR. */
public final class MirrorVideoTest {
    static final byte[] SPS = {0,0,0,1,0x67,0x42,0x1e};
    static final byte[] PPS = {0,0,0,1,0x68,1,2};
    static final byte[] IDR = {0,0,0,1,0x65,(byte)0x88};
    static final byte[] DELTA = {0,0,0,1,0x41,(byte)0x90};
    static int checks;
    static void check(boolean ok) {
        if (!ok) throw new AssertionError("check " + checks);
        checks++;
    }
    static byte[] cat(byte[] a, byte[] b) {
        return ByteBuffer.allocate(a.length + b.length).put(a).put(b).array();
    }
    static void rect(int w, int h, int... expect) {
        check(Arrays.equals(expect, MirrorVideo.content(w,h)));
    }
    static void invalid(MirrorVideo.Output encoder, byte[] b) {
        try { encoder.packet(b, 33); throw new AssertionError("malformed packet accepted"); }
        catch (IOException expected) { checks++; }
    }

    static final class Sink extends ByteArrayOutputStream {
        final LinkedBlockingQueue<byte[]> packets = new LinkedBlockingQueue<>();
        @Override public synchronized void flush() {
            if (size() > 0) { packets.offer(toByteArray()); reset(); }
        }
        void next(int tag, int flags, byte[] bytes) throws Exception {
            byte[] frame = packets.poll(1,TimeUnit.SECONDS);
            check(frame != null);
            ByteBuffer b = ByteBuffer.wrap(frame);
            check(b.getInt() == BridgeWire.MAGIC && b.get()==tag && b.get()==flags);
            b.position(20);
            check(b.getInt()==b.remaining());
            if (bytes != null) check(b.slice().equals(ByteBuffer.wrap(bytes)));
        }
    }

    public static void main(String... args) throws Exception {
        rect(1280,720,0,0,1280,720);
        rect(2244,1080,0,52,1280,668);
        rect(1080,2244,467,0,813,720);
        rect(1080,1080,280,0,1000,720);
        try { MirrorVideo.content(0,720); throw new AssertionError("zero dimension"); }
        catch (IllegalArgumentException ok) { checks++; }
        BridgeWire wire = new BridgeWire(new BridgeWire.Events() {
            public void status(String msg) {}
            public void touch(int a,int x,int y) {}
            public void refreshVideo() {}
        });
        MirrorVideo.Output output = new MirrorVideo.Output(wire);
        invalid(output, new byte[0]);
        invalid(output, IDR);
        output.packet(DELTA, 100);
        check(!output.live && wire.videos.get()==0);
        output.packet(SPS,0);
        invalid(output, IDR);
        output.packet(PPS,0);
        output.packet(IDR,100);
        check(output.live && wire.keys.get()==1);

        PipedInputStream input = new PipedInputStream();
        PipedOutputStream pipe = new PipedOutputStream(input);
        Sink sink = new Sink();
        Thread peer = new Thread(() -> {
            try { wire.serve(input, sink, "test"); } catch (IOException stopped) {}
        });
        peer.setDaemon(true);
        peer.start();
        try {
            sink.next(1,0,null);
            output.packet(DELTA,110);
            output.packet(IDR,120);
            sink.next(2,2,cat(SPS,PPS));
            sink.next(2,1,IDR);
            output.packet(DELTA,130);
            sink.next(2,0,DELTA);

            MirrorVideo paused = new MirrorVideo(null,wire,null);
            paused.close();
            check("等待画面".equals(wire.videoInfo));
            MirrorVideo.Output restarted = new MirrorVideo.Output(wire);
            invalid(restarted, IDR);
            restarted.packet(DELTA,140);
            restarted.packet(cat(cat(SPS,PPS),IDR),150);
            sink.next(2,2,cat(SPS,PPS));
            sink.next(2,3,cat(cat(SPS,PPS),IDR));
            check(restarted.live && sink.packets.isEmpty());
        } finally {
            pipe.close();
            wire.close();
            peer.join(500);
        }
        System.out.println("MirrorVideo: " + checks + " checks passed");
    }
}
