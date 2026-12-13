package resonate.audio;

import paulscode.sound.*;
import java.net.URL;
import java.io.*;
import java.util.*;
import javax.sound.sampled.AudioFormat;
import java.util.concurrent.locks.LockSupport;

/** The game registers the codecs (including legacy .mus). Never decode on the audio thread. */
public final class Decoder {
    private final LinkedHashMap<String,Clip> samples=new LinkedHashMap<>(64,.75f,true);
    private static final int CACHE_BYTES=42*1024*1024;
    private int used;
    private record Clip(int rate,float[] data,float[] sides) implements Signal {
        public boolean stereo(){return sides!=null;}
        public long ready(){return data.length;}
        public boolean finished(){return true;}
        public float mono(long i){return data[(int)i];}
        public float side(long i){return sides[(int)i];}
        int bytes(){return data.length*(sides==null?4:8);}
    }
    public Signal open(URL url,String name,boolean stream)throws IOException {
        String key=url.toExternalForm();
        if(!stream){Clip clip=samples.get(key);if(clip!=null)return clip;}
        ICodec codec=SoundSystemConfig.getCodec(name);
        if(codec==null)throw new IOException("Unknown codec "+name);
        boolean owned=true;
        try{
            codec.reverseByteOrder(false);
            if(!codec.initialize(url))throw new IOException("Cannot decode "+name);
            if(stream){
                Stream s=new Stream(codec);owned=false;return s;
            }
            Clip clip=unpack(codec.readAll());
            if(clip.bytes()<=CACHE_BYTES){
                while(!samples.isEmpty()&&used+clip.bytes()>CACHE_BYTES){
                    Iterator<Clip> i=samples.values().iterator();used-=i.next().bytes();i.remove();
                }
                samples.put(key,clip);used+=clip.bytes();
            }
            return clip;
        }finally{if(owned)codec.cleanup();}
    }
    private static Clip unpack(SoundBuffer sound)throws IOException{
        if(sound==null||sound.audioData==null)throw new IOException("Empty audio buffer");
        AudioFormat f=sound.audioFormat;int channels=f.getChannels(),bits=f.getSampleSizeInBits();
        int bytes=bits/8,stride=f.getFrameSize(),rate=(int)f.getSampleRate();
        if((bits!=8&&bits!=16)||channels<1||channels>2||stride<bytes*channels||rate<4000||rate>192000)
            throw new IOException("Unsupported PCM "+f);
        boolean be=f.isBigEndian(),unsigned=AudioFormat.Encoding.PCM_UNSIGNED.equals(f.getEncoding());
        byte[] b=sound.audioData;int frames=b.length/stride;
        if(frames<1||frames>8_388_608)throw new IOException("Unexpected clip length");
        float[] mono=new float[frames],side=channels==2?new float[frames]:null;
        for(int i=0;i<frames;i++){
            int p=i*stride;float left=sample(b,p,bytes,be,unsigned);
            if(side!=null){
                float right=sample(b,p+bytes,bytes,be,unsigned);
                mono[i]=(left+right)*.5f;side[i]=(left-right)*.5f;
            }else mono[i]=left;
        }
        sound.cleanup();return new Clip(rate,mono,side);
    }
    private static float sample(byte[] b,int at,int bytes,boolean be,boolean unsigned){
        if(bytes==1)return (unsigned?(b[at]&255)-128:b[at])*(1f/128);
        int n=(b[at+(be?1:0)]&255)|(b[at+(be?0:1)]<<8);
        return (unsigned?(n&65535)-32768:n)*(1f/32768);
    }
    /** A bounded producer ring for records: at most 5.46 seconds per channel at 48k. */
    private static final class Stream implements Signal,Runnable{
        static final int MASK=262143;
        final float[] mono=new float[MASK+1],side;
        final ICodec codec;
        final int rate;
        volatile long produced,consumed;
        volatile boolean done,closed;
        Stream(ICodec c)throws IOException{
            codec=c;
            Clip first=unpack(codec.read());
            rate=first.rate;side=first.stereo()?new float[MASK+1]:null;
            push(first);Thread worker=new Thread(this,"Resonate – record decoder");worker.setDaemon(true);worker.start();
        }
        private void push(Clip chunk)throws IOException{
            if(chunk.ready()>MASK||chunk.rate!=rate||chunk.stereo()!=stereo())throw new IOException("Record format changed");
            while(!closed&&produced-consumed+chunk.ready()>MASK)LockSupport.parkNanos(8000000);
            if(closed)return;
            for(int i=0;i<chunk.ready();i++){
                int k=(int)(produced+i)&MASK;mono[k]=chunk.data[i];if(side!=null)side[k]=chunk.sides[i];
            }
            produced+=chunk.ready();
        }
        public void run(){
            try{
                while(!closed&&!codec.endOfStream()){
                    SoundBuffer b=codec.read();if(b==null)break;push(unpack(b));
                }
            }catch(Exception e){if(!closed)System.err.println("[Resonate] Record ended early: "+e);}
            finally{done=true;codec.cleanup();}
        }
        public boolean finished(){return done;}
        public int rate(){return rate;}
        public boolean stereo(){return side!=null;}
        public float mono(long frame){return mono[(int)frame&MASK];}
        public float side(long frame){return side[(int)frame&MASK];}
        public long ready(){return produced;}
        public void consumed(long frame){consumed=frame;}
        public void close(){closed=true;}
    }
}
