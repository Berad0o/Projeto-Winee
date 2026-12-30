package com.k2fsa.sherpa.onnx;

/** Read field by field by the native library: the names must stay. */
public final class SpeakerEmbeddingExtractorConfig {
    private final String model;
    private final int numThreads;
    private final boolean debug = false;
    private final String provider = "cpu";

    public SpeakerEmbeddingExtractorConfig(String model, int threads) { this.model = model; numThreads = threads; }

    public String getModel() { return model; }
    public int getNumThreads() { return numThreads; }
    public boolean getDebug() { return debug; }
    public String getProvider() { return provider; }
}
