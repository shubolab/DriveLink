"""JVM-only receiver regression. MediaCodec and AudioTrack are test doubles (no real decoding)."""
from pathlib import Path
from subprocess import run
from tempfile import TemporaryDirectory

here = Path(__file__).resolve().parent
stubs = {
    'android.os.HandlerThread': '''class HandlerThread {
        java.util.concurrent.ScheduledExecutorService exec=java.util.concurrent.Executors.newSingleThreadScheduledExecutor();
        public HandlerThread(String name){}
        public void start(){}
        public HandlerThread getLooper(){return this;}
        public boolean quitSafely(){exec.shutdownNow();return true;}
    }''',
    'android.os.Handler': '''class Handler {
        HandlerThread target;
        public Handler(HandlerThread t){target=t;}
        public boolean postDelayed(Runnable r,long ms){
            target.exec.schedule(r,ms,java.util.concurrent.TimeUnit.MILLISECONDS);
            return true;
        }
    }''',
    'android.util.Log': '''class Log {
        public static List<String> entries=new java.util.concurrent.CopyOnWriteArrayList<>();
        public static int i(String tag,String text){entries.add(tag+" "+text); return 0;}
        public static int w(String tag,String text){throw new AssertionError(text);}
    }''',
    'android.view.Surface': 'class Surface { public boolean isValid(){return true;} }',
    'org.json.JSONException': 'class JSONException extends Exception {}',
    'org.json.JSONObject': '''class JSONObject {
        public JSONObject(String s) throws JSONException {}
        public int optInt(String k) {return k.equals("width")?1280:720;}
    }''',
    'android.media.MediaFormat': '''class MediaFormat {
        public static final String KEY_WIDTH="width",KEY_HEIGHT="height",KEY_MAX_INPUT_SIZE="max",
            KEY_PRIORITY="priority", KEY_PCM_ENCODING="pcm",KEY_CHANNEL_COUNT="channels",KEY_SAMPLE_RATE="rate";
        Map<String,Integer> ints = new HashMap<>();
        Map<String,ByteBuffer> buffers = new HashMap<>();
        public static MediaFormat createVideoFormat(String mime,int w,int h){
            MediaFormat f=new MediaFormat();
            f.setInteger(KEY_WIDTH,w); f.setInteger(KEY_HEIGHT,h); return f;
        }
        public static MediaFormat createAudioFormat(String mime,int r,int c){
            MediaFormat f=new MediaFormat();
            f.setInteger(KEY_SAMPLE_RATE,r); f.setInteger(KEY_CHANNEL_COUNT,c); return f;
        }
        public boolean containsKey(String k){return ints.containsKey(k);}
        public int getInteger(String k){return ints.get(k);}
        public void setInteger(String k,int n){ints.put(k,n);}
        public void setByteBuffer(String k,ByteBuffer b){buffers.put(k,b);}
    }''',
    'android.media.MediaCodec': '''class MediaCodec {
        public static final int INFO_TRY_AGAIN_LATER=-1, INFO_OUTPUT_FORMAT_CHANGED=-2,
            BUFFER_FLAG_KEY_FRAME=1, BUFFER_FLAG_CODEC_CONFIG=2;
        public static class BufferInfo {public long presentationTimeUs;public int offset,size,flags;}
        public static volatile int rendered,aacFrames;
        public interface OnFrameRenderedListener { void onFrameRendered(MediaCodec c,long pts,long ns); }
        OnFrameRenderedListener listener; android.os.Handler handler;
        public String getName(){return "mock.avc";}
        public void setOnFrameRenderedListener(OnFrameRenderedListener l,android.os.Handler h){listener=l; handler=h;}
        final ByteBuffer input=ByteBuffer.allocate(2048);
        MediaFormat format;
        boolean first=true,ready,video,seenKey;
        long lastPts=-1;
        public static MediaCodec createDecoderByType(String mime){return new MediaCodec();}
        public void configure(MediaFormat f,Object surface,Object x,int y){
            video = surface!=null;
            format=f;
            if(video){
                assert f.buffers.get("csd-0").getInt(0)==1;
                assert (f.buffers.get("csd-0").get(4)&31)==7;
                assert (f.buffers.get("csd-1").get(4)&31)==8;
            }else assert f.buffers.get("csd-0").getShort(0)==0x1190;
        }
        public void start(){}
        public int dequeueInputBuffer(long t){return 0;}
        public ByteBuffer getInputBuffer(int i){return input;}
        public void queueInputBuffer(int i,int off,int size,long pts,int flags){
            assert !ready;
            ready=true;
            if(!video){
                assert size==2 && input.get(0)==7; aacFrames++; return;
            }
            assert pts>0 && pts>lastPts;lastPts=pts;
            if(!seenKey)assert flags==1;
            seenKey=true;
        }
        public int dequeueOutputBuffer(BufferInfo info,long t){
            if(first){first=false;return -2;}
            if(!ready)return -1;
            ready=false;
            info.size=12;info.presentationTimeUs=lastPts; return 0;
        }
        public MediaFormat getOutputFormat(){return format;}
        public ByteBuffer getOutputBuffer(int i){return ByteBuffer.allocate(12);}
        public void releaseOutputBuffer(int i,long ns){
            assert Math.abs(System.nanoTime()-ns)<1000000000L;
            releaseOutputBuffer(i,true);
        }
        public void releaseOutputBuffer(int i,boolean render){
            if(render){
                long ns=++rendered*16666667L,pts=lastPts;
                handler.postDelayed(()->listener.onFrameRendered(this,pts,ns),0);
            }
        }
        public void release(){}
    }''',
    'android.media.AudioAttributes': '''class AudioAttributes {
        public static final int USAGE_MEDIA=0, CONTENT_TYPE_UNKNOWN=0;
        public static class Builder {
            public Builder setUsage(int u){return this;}
            public Builder setContentType(int t){return this;}
            public AudioAttributes build(){return null;}
        }
    }''',
    'android.media.AudioFormat': '''class AudioFormat {
        public static final int CHANNEL_OUT_MONO=1, CHANNEL_OUT_STEREO=2, ENCODING_PCM_16BIT=2;
        public static class Builder {
            public Builder setEncoding(int e){return this;}
            public Builder setSampleRate(int r){return this;}
            public Builder setChannelMask(int m){return this;}
            public AudioFormat build(){return null;}
        }
    }''',
    'android.media.AudioTrack': '''class AudioTrack {
        public static final int MODE_STREAM=1, WRITE_BLOCKING=0;
        public static volatile int bytes;
        public static int getMinBufferSize(int r,int c,int p){return 512;}
        public static class Builder {
            public Builder setAudioAttributes(AudioAttributes a){return this;}
            public Builder setAudioFormat(AudioFormat f){return this;}
            public Builder setTransferMode(int m){return this;}
            public Builder setBufferSizeInBytes(int n){return this;}
            public AudioTrack build(){return new AudioTrack();}
        }
        public void play(){}
        public void pause(){}
        public void flush(){}
        public void release(){}
        public int write(ByteBuffer b,int n,int mode){
            int k=Math.min(n,4); b.position(b.position()+k);bytes+=k;return k;
        }
    }''',
    'io.shubolab.carbridge.ReceiverTest': '''class ReceiverTest {
        static final int MAGIC=0x444c4231;
        static int seq=0;
        static byte[] cfg={0,0,1,0x67,66,30,0,0,0,1,0x68,5};
        static byte[] key={0,0,0,1,0x65,(byte)128,23};
        static byte[] delta={0,0,1,0x41,(byte)128,17};
        static byte[] pcm=ByteBuffer.allocate(16).putInt(48000).putShort((short)2).array();
        static byte[] aac=ByteBuffer.allocate(17).putInt(48000).putShort((short)2).putShort((short)0)
            .put(new byte[]{(byte)255,(byte)241,76,(byte)128,1,63,(byte)252,7,8}).array();
        static void send(DataOutputStream d,int type,int flags,byte[] payload)throws Exception{
            d.writeInt(MAGIC); d.writeByte(type); d.writeByte(flags); d.writeShort(9);
            d.writeInt(seq++); d.writeLong(123); d.writeInt(payload.length);
            d.write(payload); d.flush();
        }
        static void until(java.util.function.BooleanSupplier predicate) throws Exception {
            for(int i=0; i<250 && !predicate.getAsBoolean();i++)Thread.sleep(10);
            assert predicate.getAsBoolean();
        }
        static int message(DataInputStream in,int kind,int seq)throws Exception{
            assert in.readInt()==MAGIC;
            assert in.readUnsignedByte()==kind;
            assert in.readByte()==0;
            int id=in.readUnsignedShort();
            assert in.readInt()==seq;
            long pts=in.readLong();
            if(kind==6)assert id==9 && pts==123;
            return in.readInt();
        }
        public static void main(String[] args)throws Exception{
            assert CarVideo.pace(100000000L,0,16667,50000000L)==100000000L;
            assert CarVideo.pace(100000000L,99000000L,16667,50000000L)==115667000L;
            assert CarVideo.pace(100000000L,149000000L,16667,50000000L)==150000000L;
            assert CarVideo.pace(100000000L,149000000L,16667,0L)==100000000L;
            assert CarVideo.pace(100000000L,149000000L,166666,50000000L)==100000000L;
            assert CarVideo.pace(100000000L,1000000L,16666,50000000L)==100000000L;
            CarVideo v=new CarVideo(new android.view.Surface());
            v.offer(delta,1,1280,720);
            assert v.waitKey && v.dropped==1;
            v.offer(key,1,1280,720);
            assert v.waitKey;
            v.offer(cfg,1,1280,720);
            v.offer(key,1,1280,720);
            v.offer(new byte[]{0,0,1,0x65,6},1,1280,720);
            for(int i=0;i<39;i++)v.offer(delta,i==3?-2:2+i,1280,720);
            assert !v.waitKey && v.generation==0;
            v.start();
            until(()->v.rendered==40 && v.submitted==40);
            assert v.decoded==40 && v.received==42 && v.ptsFixed==2;
            assert v.visible && MediaCodec.rendered==40;
            until(()->android.util.Log.entries.stream().anyMatch(t->t.contains("renderP95Ms=16.667")
                && t.contains("intervals=39") && t.contains("renderTotal=40") && t.contains("codec=mock.avc")));
            until(()->android.util.Log.entries.stream().anyMatch(t->t.contains("mode=idle") && t.contains("render=0 ")));
            v.finish();
            v.join(1000);
            assert !v.isAlive();
            CarVideo full=new CarVideo(null);
            full.offer(cfg,1,1280,720);full.offer(key,1,1280,720);
            for(int i=0;i<40;i++)full.offer(delta,2+i,1280,720);
            assert full.waitKey && full.generation==1;
            full.offer(key,99,1280,720);
            assert !full.waitKey;
            PipedInputStream source=new PipedInputStream();
            DataOutputStream sender=new DataOutputStream(new PipedOutputStream(source));
            ByteArrayOutputStream sink=new ByteArrayOutputStream();
            CarSession s=new CarSession(new android.view.Surface(),source,sink);
            Thread reader=new Thread(()->{
                try{s.receive();}catch(EOFException expected){}catch(Exception e){throw new AssertionError(e);}
                finally{s.close();}
            });
            reader.start();
            Thread.sleep(120);
            assert sink.size()==0 && s.video.state.contains("授权");
            sender.write(new byte[]{15,0,0,0,1,6,8});
            send(sender,1,0,"{}".getBytes("UTF-8"));
            until(()->sink.size()==24);
            send(sender,2,2,cfg);send(sender,2,1,key);send(sender,2,0,delta);
            send(sender,3,0,pcm);
            send(sender,5,0,new byte[]{45});
            until(()->s.video.decoded==2 && sink.size()==49);
            assert s.video.visible && AudioTrack.bytes==0;
            s.audio.enable(true);
            send(sender,3,0,pcm);send(sender,3,1,aac);
            until(()->AudioTrack.bytes==20);
            assert MediaCodec.aacFrames==1;
            s.audio.enable(false);
            s.touch(0,0,0);s.touch(2,123,456);s.touch(1,1000000,1000000);
            until(()->sink.size()==157);
            seq++;
            send(sender,2,0,delta);
            until(()->s.video.waitKey);
            until(()->sink.size()>=181);
            ByteBuffer ping=ByteBuffer.wrap(sink.toByteArray());
            assert ping.get(157+4)==5;
            sender.writeInt(MAGIC);sender.writeByte(6);sender.writeByte(0);sender.writeShort(0);
            sender.writeInt(seq++);sender.writeLong(ping.getLong(157+12));sender.writeInt(0);sender.flush();
            until(()->s.stats().contains("RTT"));
            Thread.sleep(2600);
            send(sender,2,1,key);
            until(()->s.video.visible);
            DataInputStream r=new DataInputStream(new ByteArrayInputStream(sink.toByteArray()));
            assert message(r,8,0)==0;
            assert message(r,6,1)==1 && r.read()==45;
            int counter=2;
            for(int[] t:new int[][]{{0,0,0},{2,123,456},{1,1000000,1000000}}){
                assert message(r,7,counter++)==12;
                for(int value:t)assert r.readInt()==value;
            }
            int requests=0, beats=0;
            while(r.available()>0){
                assert r.readInt()==MAGIC;
                int k=r.readUnsignedByte();
                if(k==5)beats++; else if(k==8)requests++; else assert false;
                r.skipBytes(3);assert r.readInt()==counter++;
                assert r.readLong()>0 && r.readInt()==0;
            }
            assert beats>=4 && requests==1;
            assert s.stats().contains("fps");
            sender.close();
            reader.join(1000);s.video.join(1000);s.audio.join(1000);
            assert !reader.isAlive()&&!s.video.isAlive()&&!s.audio.isAlive();
            System.out.println("CarSession JVM simulation passed: framing / 40-frame burst / recovery / controls / audio routing");
        }
    }'''
}
with TemporaryDirectory(dir=here) as directory:
    tmp = Path(directory)
    for name, source in stubs.items():
        package, cls = name.rsplit('.', 1)
        (tmp / (cls + '.java')).write_text(
            'package ' + package + ';\nimport java.io.*; import java.nio.*; import java.util.*; '
            'import android.media.*;\npublic ' + source, encoding='utf-8')
    units = [here.parent / (cls+'.java') for cls in ('CarVideo', 'CarSession', 'CarAudio')]
    run(['javac', '-encoding', 'UTF-8', '-Xlint:-options','--release', '8', '-d', tmp, *units, *tmp.glob('*.java')], check=True)
    run(['java', '-ea', '-cp', tmp, 'io.shubolab.carbridge.ReceiverTest'], check=True, timeout=18)
