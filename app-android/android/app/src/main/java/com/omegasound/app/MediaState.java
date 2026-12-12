package com.omegasound.app;

/** Lo que está sonando, compartido entre la app y los controles de música. */
final class MediaState {
    static volatile String title = "OmegaSound";
    static volatile String artist = "";
    static volatile String image = "";
    static volatile boolean playing;
    static volatile boolean live;
    static volatile double position;
    static volatile double duration;
    static volatile long stamp;

    private MediaState() { }
}
