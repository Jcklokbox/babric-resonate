package resonate.geo;

import java.util.List;

/** Estimated diffuse decay times in seconds, late-field send and its entry route. */
public record Result(List<Path> paths, float rtLow, float rtMid, float rtHigh, float wet, long feedKey) {
    public Result { paths = List.copyOf(paths); }
    public Result(List<Path> paths,float rtLow,float rtMid,float rtHigh,float wet){
        this(paths,rtLow,rtMid,rtHigh,wet,0);
    }
}
