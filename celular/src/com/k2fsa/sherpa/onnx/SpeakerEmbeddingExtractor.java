package com.k2fsa.sherpa.onnx;

import android.content.res.AssetManager;

/** Turns a voice into numbers that are alike for the same person. Native code: sherpa-onnx (Apache 2.0). */
public final class SpeakerEmbeddingExtractor implements AutoCloseable {
    static { System.loadLibrary("sherpa-onnx-jni"); }

    private final long ptr;

    public SpeakerEmbeddingExtractor(AssetManager assets, SpeakerEmbeddingExtractorConfig config) {
        ptr = newFromAsset(assets, config);
        if (ptr == 0) throw new IllegalStateException("o modelo de voz não abriu");
    }

    public float[] of(float[] samples, int rate) {
        try (OnlineStream s = new OnlineStream(createStream(ptr))) {
            s.accept(samples, rate);
            return isReady(ptr, s.ptr) ? compute(ptr, s.ptr) : null;
        }
    }

    @Override public void close() { delete(ptr); }

    private native long newFromAsset(AssetManager assets, SpeakerEmbeddingExtractorConfig config);
    private native void delete(long ptr);
    private native long createStream(long ptr);
    private native boolean isReady(long ptr, long stream);
    private native float[] compute(long ptr, long stream);
}
