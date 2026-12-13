package resonate;

import java.util.Arrays;
import java.util.Locale;

/** Game-thread measurements only. Sorting happens on explicit request, not in the frame loop. */
final class FrameStats {
    private static final int SIZE=4096;
    private final long[] frame=new long[SIZE],scene=new long[SIZE];
    private int index,count;
    private long previous;
    void reset(){index=count=0;previous=0;}
    void gap(){previous=0;}
    void note(long start){
        if(previous!=0){
            frame[index]=start-previous;scene[index]=System.nanoTime()-start;
            index=(index+1)&(SIZE-1);count=Math.min(SIZE,count+1);
        }
        previous=start;
    }
    String report(){
        if(count<2)return "frames="+count;
        long[] intervals=Arrays.copyOf(frame,count),capture=Arrays.copyOf(scene,count);
        Arrays.sort(intervals);Arrays.sort(capture);
        int p95=(count*95-1)/100,p99=(count*99-1)/100;
        // Don't pollute the next interval with formatting/sorting above.
        gap();
        return String.format(Locale.ROOT,"frames=%d fpsProxy=%.1f p99Frame=%.3fms p95Scene=%.3fms",
            count,1e9/Math.max(1,intervals[count/2]),intervals[p99]*1e-6,capture[p95]*1e-6);
    }
}
