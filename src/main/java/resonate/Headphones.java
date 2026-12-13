package resonate;

import java.io.*;
import java.nio.*;
import java.util.*;
import javax.sound.sampled.*;
import resonate.audio.*;
import resonate.audio.Mixer;
import resonate.geo.*;

/**
 * Standalone listening experiment; uses the same binaural DSP as the client.
 * No game or OpenAL classes are needed to run it. Pan is a centred, equal-power
 * control, not a recording of a particular vanilla installation.
 */
public final class Headphones {
    private static final AudioFormat FORMAT=new AudioFormat(48000,16,2,true,false);
    private static final int FRAMES=48000*3/4;
    private static final Vec ORIGIN=new Vec(0,0,0);
    private static final Vec[] TARGET={new Vec(0,0,3),new Vec(0,0,-3),new Vec(0,3,0),new Vec(0,-3,0)};
    private static final String[] LABEL={"спереди","сзади","сверху","снизу"};

    private record Sample(float[] x) implements Signal {
        public int rate(){return 48000;}
        public long ready(){return x.length;}
        public boolean finished(){return true;}
        public float mono(long i){return x[(int)i];}
    }

    private static Sample pulses(){
        float[] x=new float[FRAMES];Random random=new Random(3475);
        for(int burst=0;burst<3;burst++)for(int k=0;k<7300;k++){
            double t=k/7300.0;
            x[3600+burst*9600+k]=(float)((random.nextDouble()-.5)*Math.sin(t*Math.PI)*.44);
        }
        return new Sample(x);
    }
    private static byte[] render(Hrtf h,Sample noise,int position,boolean binaural){
        Mixer m=new Mixer(h);m.travel=false;
        Vec target=TARGET[position];
        Voice voice=new Voice(noise,target,1,1,1,false,0);
        voice.solution=new Result(List.of(new resonate.geo.Path(0,target,3,1,1,1)),0,0,0,0);
        m.enqueue(voice);
        short[] block=new short[2*Mixer.BLOCK],out=new short[FRAMES*2];double power=0;
        for(int i=0;i<FRAMES;i+=Mixer.BLOCK){
            if(binaural)m.render(block);
            for(int j=0;j<Math.min(Mixer.BLOCK,FRAMES-i);j++){
                for(int c=0;c<2;c++){
                    short value=binaural?block[j*2+c]:(short)Math.round(23000*noise.x[i+j]);
                    out[(i+j)*2+c]=value;power+=value*(double)value;
                }
            }
        }
        // Identical broadband RMS for every direction. No separate ear normalisation.
        double scale=780/Math.sqrt(power/out.length);
        ByteBuffer data=ByteBuffer.allocate(4*FRAMES).order(ByteOrder.LITTLE_ENDIAN);
        for(short value:out){
            long v=Math.round(value*scale);
            if(Math.abs(v)>26000)throw new IllegalArgumentException("Unusable profile or input");
            data.putShort((short)v);
        }
        return data.array();
    }
    private static double rms(byte[] data){
        ShortBuffer b=ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer();
        double v=0;while(b.hasRemaining()){double s=b.get();v+=s*s;}return Math.sqrt(v/b.capacity());
    }
    private record Trial(int mode,int target){}
    private static void blind(byte[][][] data)throws Exception {
        ArrayList<Trial> trials=new ArrayList<>(48);
        for(int mode=0;mode<2;mode++)for(int target=0;target<4;target++)for(int i=0;i<6;i++)trials.add(new Trial(mode,target));
        Collections.shuffle(trials);
        int[][] score=new int[2][2];int index=0;
        BufferedReader reader=new BufferedReader(new InputStreamReader(System.in));
        System.out.println("Надень стереонаушники. Начни с малой громкости. Отключи другие объёмные эффекты.");
        System.out.println("Сравним HRTF и ровную центральную панораму, всего 48 проб. Без движения головы.");
        System.out.println("1 или 2 — ответ, Enter — повтор, q — выход. Результаты только в конце. Enter для старта.");
        String start=reader.readLine();if(start==null||start.equalsIgnoreCase("q"))return;
        try(SourceDataLine line=AudioSystem.getSourceDataLine(FORMAT)){
            line.open(FORMAT);line.start();
            for(Trial trial:trials){
                int pair=trial.target/2;
                System.out.printf("%02d / 48    1: %s    2: %s%n",++index,LABEL[pair*2],LABEL[pair*2+1]);
                byte[] sample=data[trial.mode][trial.target];
                while(true){
                    line.write(sample,0,sample.length);line.drain();
                    String answer=reader.readLine();
                    if(answer==null||answer.equalsIgnoreCase("q"))return;
                    if(answer.equals("1")||answer.equals("2")){
                        if(answer.charAt(0)-'1'==trial.target%2)score[trial.mode][pair]++;
                        break;
                    }
                }
            }
        }
        for(int i=0;i<2;i++)System.out.printf("%s: спереди/сзади %d/12, сверху/снизу %d/12, всего %d/24%n",
            i==0?"Панорама":"HRTF",score[i][0],score[i][1],score[i][0]+score[i][1]);
        System.out.println("Одна серия не даёт окончательного ответа. Проверь повторяемость на другой серии.");
    }
    private static void compare(byte[][][] data,File file)throws IOException{
        ByteArrayOutputStream raw=new ByteArrayOutputStream();
        for(int i=0;i<4;i++){raw.write(data[0][i]);raw.write(data[1][i]);}
        try(AudioInputStream stream=new AudioInputStream(new ByteArrayInputStream(raw.toByteArray()),FORMAT,8L*FRAMES)){
            AudioSystem.write(stream,AudioFileFormat.Type.WAVE,file);
        }
    }
    public static void main(String[] args)throws Exception{
        if(args.length!=1||!(args[0].equals("--listen")||args[0].equals("--check")||args[0].equals("--compare"))){
            System.out.println("Resonate · Java 17\n--listen : 48 слепых проб\n--compare : записать Resonate-AB.wav\n--check : самопроверка без устройства");
            return;
        }
        Hrtf h=Hrtf.load(null);Sample sample=pulses();
        byte[][][] data=new byte[2][4][];
        for(int mode=0;mode<2;mode++)for(int i=0;i<4;i++){
            byte[] pcm=data[mode][i]=render(h,sample,i,mode==1);
            if(Math.abs(rms(pcm)-780)>1)throw new AssertionError("RMS mismatch");
            if(mode==0&&!Arrays.equals(data[0][0],pcm))throw new AssertionError("bad control");
        }
        if(Arrays.equals(data[1][0],data[1][1])||Arrays.equals(data[1][2],data[1][3]))
            throw new AssertionError("Identical binaural stimuli");
        switch(args[0]){
            case "--listen" -> blind(data);
            case "--compare" -> {
                File file=new File("Resonate-AB.wav");
                if(!file.createNewFile())throw new IOException("Resonate-AB.wav уже существует.");
                compare(data,file);
                System.out.println("Resonate-AB.wav: спереди, сзади, сверху, снизу. В каждой паре: панорама, затем HRTF.");
            }
            default -> System.out.println("Headphone calibration: PASS | 8 stimuli, RMS 780 ±1, same control for all positions");
        }
    }
}
