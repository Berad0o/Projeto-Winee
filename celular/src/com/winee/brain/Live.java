package com.winee.brain;

import android.util.Base64;

import org.java_websocket.client.WebSocketClient;
import org.java_websocket.drafts.Draft_6455;
import org.java_websocket.handshake.ServerHandshake;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** One spoken conversation with Gemini Live, over its WebSocket. */
final class Live {
    interface Listener {
        void onReady();
        void onAudio(byte[] pcm24k);
        void onHeard(String text);
        void onSaid(String text);
        void onTurnComplete();
        void onInterrupted();
        /** With it a later conversation goes on from here. */
        void onHandle(String handle);
        void onTool(String id, String name, JSONObject args);
        /** What the last answer cost, as Gemini counts it. */
        void onUsage(long tokens);
        /** Once, however it ended; reason is null after close(). */
        void onClosed(String reason);
    }

    private static final String URL = "wss://generativelanguage.googleapis.com/ws/"
            + "google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent";

    private final Listener listener;
    private volatile WebSocketClient ws;
    private final String key, setup;
    private int tries;
    private final List<String> early = new ArrayList<>();
    private volatile boolean ready, closing;
    private volatile boolean ended;

    Live(String key, String model, String voice, String system, JSONArray functions,
         String handle, Listener l)
            throws JSONException {
        listener = l;
        this.key = key;
        JSONObject setup = new JSONObject().put("setup", new JSONObject()
                .put("model", model)
                .put("generationConfig", new JSONObject()
                        .put("responseModalities", new JSONArray().put("AUDIO"))
                        .put("speechConfig", new JSONObject().put("voiceConfig", new JSONObject()
                                .put("prebuiltVoiceConfig", new JSONObject().put("voiceName", voice)))))
                .put("systemInstruction", new JSONObject().put("parts",
                        new JSONArray().put(new JSONObject().put("text", system))))
                // Not googleSearch: its own quota is empty on a free key, and then the whole conversation is refused.
                .put("tools", new JSONArray().put(new JSONObject().put("functionDeclarations", functions)))
                .put("sessionResumption", handle == null ? new JSONObject() : new JSONObject().put("handle", handle))
                .put("contextWindowCompression", new JSONObject().put("slidingWindow", new JSONObject()))
                .put("inputAudioTranscription", new JSONObject())
                .put("outputAudioTranscription", new JSONObject()));
        this.setup = setup.toString();
    }

    private WebSocketClient socket() {
        // In a header, so the key is in no address and no log.
        WebSocketClient w = new WebSocketClient(URI.create(URL), new Draft_6455(),
                Collections.singletonMap("x-goog-api-key", key), 10_000) {
            @Override public void onOpen(ServerHandshake h) { send(setup); }
            @Override public void onMessage(String s) { if (this == ws) handle(s); }
            @Override public void onMessage(ByteBuffer b) {
                if (this == ws) handle(StandardCharsets.UTF_8.decode(b).toString());
            }
            @Override public void onClose(int code, String reason, boolean remote) {
                if (this == ws) end(code + " " + reason);
            }
            @Override public void onError(Exception e) { if (this == ws) end(String.valueOf(e.getMessage())); }
        };
        w.setConnectionLostTimeout(20);
        return w;
    }

    /** On a poor network the first messages can get lost: no answer in 6 s, a new connection.
     *  What was said meanwhile is in `early` and goes with it. */
    void open() {
        WebSocketClient w = ws = socket();
        w.connect();
        Thread t = new Thread(() -> {
            try { Thread.sleep(6000); } catch (InterruptedException e) { return; }
            if (ready || closing || ended || w != ws || ++tries > 3) return;
            Log.add("A internet está lenta; tentando de novo.");
            open();
            w.close();
        }, "LiveRetry");
        t.setDaemon(true);
        t.start();
    }

    void close() { closing = true; WebSocketClient w = ws; if (w != null) w.close(); end(null); }

    void audio(short[] pcm16k) {
        ByteBuffer b = ByteBuffer.allocate(pcm16k.length * 2).order(ByteOrder.LITTLE_ENDIAN);
        b.asShortBuffer().put(pcm16k);
        send("{\"realtimeInput\":{\"audio\":{\"mimeType\":\"audio/pcm;rate=16000\",\"data\":\""
                + Base64.encodeToString(b.array(), Base64.NO_WRAP) + "\"}}}");
    }

    void text(String s) {
        try {
            send(new JSONObject().put("clientContent", new JSONObject()
                    .put("turns", new JSONArray().put(new JSONObject().put("role", "user")
                            .put("parts", new JSONArray().put(new JSONObject().put("text", s)))))
                    .put("turnComplete", true)).toString());
        } catch (JSONException ignored) { }
    }

    void toolResult(String id, String name, String result) {
        try {
            send(new JSONObject().put("toolResponse", new JSONObject().put("functionResponses",
                    new JSONArray().put(new JSONObject().put("id", id).put("name", name)
                            .put("response", new JSONObject().put("result", result))))).toString());
        } catch (JSONException ignored) { }
    }

    private void send(String s) {
        synchronized (early) {
            if (!ready) { early.add(s); return; }
        }
        try { ws.send(s); } catch (RuntimeException e) { end(e.getMessage()); }
    }

    private void handle(String s) {
        try {
            JSONObject m = new JSONObject(s);
            if (m.has("setupComplete")) {
                synchronized (early) {
                    for (String e : early) ws.send(e);
                    early.clear();
                    ready = true;
                }
                listener.onReady();
            }
            JSONObject c = m.optJSONObject("serverContent");
            if (c != null) {
                if (c.optBoolean("interrupted")) listener.onInterrupted();
                JSONObject turn = c.optJSONObject("modelTurn");
                JSONArray parts = turn == null ? null : turn.optJSONArray("parts");
                for (int i = 0; parts != null && i < parts.length(); i++) {
                    JSONObject d = parts.getJSONObject(i).optJSONObject("inlineData");
                    if (d != null) listener.onAudio(Base64.decode(d.getString("data"), Base64.DEFAULT));
                }
                JSONObject t = c.optJSONObject("inputTranscription");
                if (t != null && !t.optString("text").isEmpty()) listener.onHeard(t.optString("text"));
                t = c.optJSONObject("outputTranscription");
                if (t != null && !t.optString("text").isEmpty()) listener.onSaid(t.optString("text"));
                if (c.optBoolean("turnComplete")) listener.onTurnComplete();
            }
            JSONObject used = m.optJSONObject("usageMetadata");
            if (used != null) listener.onUsage(used.optLong("totalTokenCount"));
            JSONObject h = m.optJSONObject("sessionResumptionUpdate");
            if (h != null && h.optBoolean("resumable") && !h.optString("newHandle").isEmpty())
                listener.onHandle(h.optString("newHandle"));
            JSONObject call = m.optJSONObject("toolCall");
            JSONArray calls = call == null ? null : call.optJSONArray("functionCalls");
            for (int i = 0; calls != null && i < calls.length(); i++) {
                JSONObject f = calls.getJSONObject(i);
                JSONObject args = f.optJSONObject("args");
                listener.onTool(f.optString("id"), f.getString("name"), args == null ? new JSONObject() : args);
            }
        } catch (Exception e) {
            android.util.Log.w("Winee", "mensagem do Gemini: " + e);
        }
    }

    private synchronized void end(String reason) {
        if (ended) return;
        ended = true;
        listener.onClosed(closing ? null : reason);
    }
}
