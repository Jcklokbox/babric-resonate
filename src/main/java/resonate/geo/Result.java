package resonate.geo;

import java.util.List;

/** Estimated diffuse decay times in seconds and linear late-field send. */
public record Result(List<Path> paths, float rtLow, float rtMid, float rtHigh, float wet) {
    public Result { paths = List.copyOf(paths); }
}
