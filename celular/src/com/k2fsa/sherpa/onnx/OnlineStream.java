package com.k2fsa.sherpa.onnx;

/** The sound handed to the native library (sherpa-onnx), whose own class needs Kotlin. */
public final class OnlineStream implements AutoCloseable {
    final long ptr;

    OnlineStream(long ptr) { this.ptr = ptr; }

    public void accept(float[] samples, int rate) { acceptWaveform(ptr, samples, rate); inputFinished(ptr); }

    @Override public void close() { delete(ptr); }

    private native void acceptWaveform(long ptr, float[] samples, int sampleRate);
    private native void inputFinished(long ptr);
    private native void delete(long ptr);
}
