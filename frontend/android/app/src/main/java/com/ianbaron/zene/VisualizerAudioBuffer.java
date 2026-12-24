package com.ianbaron.zene;

import androidx.media3.common.C;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.exoplayer.audio.TeeAudioProcessor;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;

@UnstableApi
final class VisualizerAudioBuffer implements TeeAudioProcessor.AudioBufferSink {
    static final VisualizerAudioBuffer INSTANCE = new VisualizerAudioBuffer();
    static final int SIZE = 1024;
    private static final int OUTPUT_RATE = 44100;
    private final byte[] left = new byte[SIZE];
    private final byte[] right = new byte[SIZE];
    private boolean enabled;
    private int sampleRate;
    private int channels;
    private int encoding;
    private int phase;
    private int next;

    VisualizerAudioBuffer() { clear(); }

    synchronized void setEnabled(boolean enabled) {
        this.enabled = enabled;
        clear();
    }

    private void clear() {
        Arrays.fill(left, (byte) 128);
        Arrays.fill(right, (byte) 128);
        phase = 0;
        next = 0;
    }

    @Override public synchronized void flush(int sampleRateHz, int channelCount, int encoding) {
        this.sampleRate = sampleRateHz;
        this.channels = channelCount;
        this.encoding = encoding;
        clear();
    }

    @Override public synchronized void handleBuffer(ByteBuffer buffer) {
        if (!enabled || encoding != C.ENCODING_PCM_16BIT || sampleRate <= 0 || channels <= 0) return;
        ByteBuffer input = buffer.duplicate().order(ByteOrder.LITTLE_ENDIAN);
        int frameBytes = channels * 2;
        while (input.remaining() >= frameBytes) {
            int l = (input.getShort() >> 8) + 128;
            int r = channels > 1 ? (input.getShort() >> 8) + 128 : l;
            if (channels > 2) input.position(input.position() + (channels - 2) * 2);
            phase += OUTPUT_RATE;
            while (phase >= sampleRate) {
                left[next] = (byte) l;
                right[next] = (byte) r;
                next = (next + 1) % SIZE;
                phase -= sampleRate;
            }
        }
    }

    synchronized byte[] snapshot() {
        byte[] result = new byte[SIZE * 2];
        for (int i = 0; i < SIZE; i++) {
            int index = (next + i) % SIZE;
            result[i] = left[index];
            result[SIZE + i] = right[index];
        }
        return result;
    }
}
