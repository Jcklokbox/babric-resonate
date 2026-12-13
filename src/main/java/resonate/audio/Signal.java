package resonate.audio;

/** Random access to decoded PCM at its native rate. Streams publish a sliding window. */
public interface Signal {
    int rate();
    long ready();
    boolean finished();
    float mono(long frame);
    default float side(long frame){return 0;}
    default boolean stereo(){return false;}
    default void consumed(long frame){}
    default void close(){}
}

