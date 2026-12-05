package com.deluxified.jukebox;

import java.util.ArrayList;
import java.util.List;

/**
 * What a song is like, worked out from its samples so the visuals can fit it: how hard it drives
 * overall, and where it changes (verse to chorus, the band coming in), with how intense each part is.
 * Plain arithmetic, no Android, so it can be run on a desk against raw PCM.
 */
final class Analysis {
    float drive;        // 0 = gentle (a voice and a guitar), 1 = flat out
    int[] cutMs;        // the start of each part; cutMs[0] = 0
    float[] intensity;  // 0..1 for each part: drive, pulled down in the quiet parts and up in the loud ones

    int part(int ms) {
        int p = 0;
        while (p + 1 < cutMs.length && cutMs[p + 1] <= ms) p++;
        return p;
    }

    static final int MIN_PART_S = 14, SPAN_S = 6;

    static Analysis of(short[] mono, int n, int rate) {
        Analysis a = new Analysis();
        int secs = n / rate;
        if (secs < 2) { a.cutMs = new int[]{0}; a.intensity = new float[]{0.5f}; a.drive = 0.5f; return a; }
        // per second: loudness in dB, the rises in loudness between ~23 ms frames (the hits) and the share of treble
        int hop = 1024, frames = n / hop;
        double[] db = new double[secs], pw = new double[secs], rises = new double[secs], treble = new double[secs];
        int[] loudFrames = new int[secs];
        double prev = -90;
        for (int f = 0; f < frames; f++) {
            double e = 0, d = 0;
            int o = f * hop;
            for (int i = 1; i < hop; i++) { double v = mono[o + i], t = v - mono[o + i - 1]; e += v * v; d += t * t; }
            int sec = Math.min(secs - 1, o / rate);
            pw[sec] += e;
            double fdb = 10 * Math.log10(e / hop / (32768.0 * 32768.0) + 1e-9);
            if (fdb > -45) {
                loudFrames[sec]++;
                if (fdb > prev) rises[sec] += fdb - prev;
                treble[sec] += Math.sqrt(d / (e + 1));
            }
            prev = fdb;
        }
        for (int s = 0; s < secs; s++) db[s] = 10 * Math.log10(pw[s] / rate / (32768.0 * 32768.0) + 1e-9);
        double[] sorted = db.clone();
        java.util.Arrays.sort(sorted);
        double loud = sorted[(int) (secs * 0.9)];
        a.drive = drive(rises, treble, loudFrames, 0, secs);

        // parts: where the loudness of the next few seconds differs most from the last few
        double[] nov = new double[secs];
        for (int s = SPAN_S; s + SPAN_S <= secs; s++) {
            double before = 0, after = 0;
            for (int k = 1; k <= SPAN_S; k++) { before += db[s - k]; after += db[s + k - 1]; }
            nov[s] = Math.abs(after - before) / SPAN_S;
        }
        List<Integer> cuts = new ArrayList<>();
        cuts.add(0);
        while (true) {
            int best = -1;
            for (int s = MIN_PART_S; s < secs - MIN_PART_S; s++) {
                if (nov[s] < 2.0 || (best >= 0 && nov[s] <= nov[best])) continue;
                boolean clear = true;
                for (int c : cuts) if (Math.abs(c - s) < MIN_PART_S) { clear = false; break; }
                if (clear) best = s;
            }
            if (best < 0) break;
            cuts.add(best);
        }
        java.util.Collections.sort(cuts);
        a.cutMs = new int[cuts.size()];
        a.intensity = new float[cuts.size()];
        for (int p = 0; p < cuts.size(); p++) {
            int from = cuts.get(p), to = p + 1 < cuts.size() ? cuts.get(p + 1) : secs;
            double m = 0;
            for (int s = from; s < to; s++) m += db[s];
            m /= Math.max(1, to - from);
            a.cutMs[p] = from * 1000;
            // the part's own drive, pulled down when it is well under the song's loud passages (10 dB under = 0.3 lower)
            a.intensity[p] = clamp(drive(rises, treble, loudFrames, from, to) + (float) Math.min(0, m - loud + 3) * 0.04f);
        }
        return a;
    }

    /** Loudness itself says little (old masters are quiet); how hard the hits land and how bright the sound is say more. */
    private static float drive(double[] rises, double[] treble, int[] loudFrames, int from, int to) {
        double r = 0, t = 0; int n = 0;
        for (int s = from; s < to; s++) { r += rises[s]; t += treble[s]; n += loudFrames[s]; }
        if (n == 0) return 0;
        double hits = r / n, edge = t / n;   // about 0.55 and 0.15 for a ballad, 0.75 and 0.22 for hard rock
        return clamp((float) (0.5 * (hits - 0.5) / 0.3 + 0.5 * (edge - 0.14) / 0.1));
    }

    static float clamp(float v) { return Math.max(0f, Math.min(1f, v)); }
}
