package dev.otectus.mcakingdoms.territory;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

/**
 * Pure version-1 continuous homeland partition (nearest warped site per kingdom).
 * Intentionally independent of Minecraft registries, chunks, and mutable runtime state.
 */
public final class HomelandV1 {
    private record P(double x, double z) {}

    private static final long G = 0x9e3779b97f4a7c15L;
    private static final double[] AMP = {.36, .15, .044, .012};
    private static final double[] WAVE = {5., 1.6, .48, .14};

    private final long[][] keys = new long[3][4];
    private final List<P> sites;
    private final List<String> ids;
    private final int originX, originZ, spacing;

    public HomelandV1(long worldSeed, String dimension, int ox, int oz,
                      int spacing, Collection<String> roster) {
        if (dimension == null || dimension.isEmpty() || spacing <= 0 || roster == null
                || roster.isEmpty() || new HashSet<>(roster).size() != roster.size()) {
            throw new IllegalArgumentException("Invalid homeland layout");
        }
        this.originX = ox;
        this.originZ = oz;
        this.spacing = spacing;
        MessageDigest d = sha();
        d.update(bytes("mcakingdoms:homelands/v1\0"));
        d.update(ByteBuffer.allocate(8).putLong(worldSeed).array());
        d.update((byte) 0);
        byte[] root = d.digest(bytes(dimension + "\0"));
        Map<String, Long> ranks = new HashMap<>();
        for (String id : roster) ranks.put(id, key(root, "owner/" + id));
        ids = roster.stream().sorted((a, b) -> {
            int cmp = Long.compareUnsigned(ranks.get(a), ranks.get(b));
            return cmp != 0 ? cmp : a.compareTo(b);
        }).toList();
        for (int j = 0; j < 3; j++) {
            for (int k = 0; k < 4; k++) keys[j][k] = key(root, "shear/" + j + "/" + k);
        }
        sites = place(ids.size(), new Seq(key(root, "sites")));
    }

    public int originX() {
        return originX;
    }

    public int originZ() {
        return originZ;
    }

    public int spacing() {
        return spacing;
    }

    public List<String> orderedIds() {
        return ids;
    }

    public String at(int x, int z) {
        return ids.get(indexAt(x, z));
    }

    public int indexAt(int x, int z) {
        double u = ((double) x - originX) / spacing;
        double v = ((double) z - originZ) / spacing;
        u += shear(v, 0);
        v += shear(u, 1);
        u += shear(v, 2);
        int winner = 0;
        double best = Double.POSITIVE_INFINITY;
        for (int i = 0; i < sites.size(); i++) {
            P p = sites.get(i);
            double dx = u - p.x, dz = v - p.z;
            double dist = dx * dx + dz * dz;
            if (dist < best || (dist == best && ids.get(i).compareTo(ids.get(winner)) < 0)) {
                best = dist;
                winner = i;
            }
        }
        return winner;
    }

    double[] warp(double u, double v) {
        u += shear(v, 0);
        v += shear(u, 1);
        u += shear(v, 2);
        return new double[]{u, v};
    }

    double[] unwarp(double u, double v) {
        u -= shear(v, 2);
        v -= shear(u, 1);
        u -= shear(v, 0);
        return new double[]{u, v};
    }

    public static String seedCheckHex(long worldSeed) {
        byte[] digest = sha().digest(ByteBuffer.allocate(8).putLong(worldSeed).array());
        StringBuilder hex = new StringBuilder(digest.length * 2);
        for (byte b : digest) {
            hex.append(Character.forDigit((b >>> 4) & 0xF, 16));
            hex.append(Character.forDigit(b & 0xF, 16));
        }
        return hex.toString();
    }

    private double shear(double t, int j) {
        double sum = 0;
        for (int k = 0; k < 4; k++) {
            long seed = keys[j][k];
            double p = t / WAVE[k];
            long i = (long) StrictMath.floor(p);
            double f = p - i, w = f * f * (3 - 2 * f);
            double a = unit(seed + i * G), b = unit(seed + (i + 1) * G);
            sum += AMP[k] * ((a + (b - a) * w) - unit(seed));
        }
        return sum;
    }

    private static List<P> place(int n, Seq rng) {
        double r = .60 * StrictMath.sqrt(n);
        for (int attempt = 0; n <= 32 && attempt < 16; attempt++) {
            List<P> ps = new ArrayList<>();
            ps.add(new P(.16 * rng.next(), .16 * rng.next()));
            while (ps.size() < n) {
                boolean found = false;
                for (int tries = 0; tries < 96; tries++) {
                    P p = new P(r * rng.next(), r * rng.next());
                    if (p.x * p.x + p.z * p.z > r * r) continue;
                    boolean ok = true;
                    for (P q : ps) {
                        double dx = p.x - q.x, dz = p.z - q.z;
                        if (dx * dx + dz * dz < .86 * .86) { ok = false; break; }
                    }
                    if (ok) { ps.add(p); found = true; break; }
                }
                if (!found) break;
            }
            if (ps.size() == n && fair(ps)) return List.copyOf(ps);
        }
        double theta = StrictMath.PI * rng.next();
        List<P> ps = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            double a = theta + i * 2.399963229728653, r0 = .75 * StrictMath.sqrt(i);
            ps.add(new P(r0 * StrictMath.cos(a), r0 * StrictMath.sin(a)));
        }
        return List.copyOf(ps);
    }

    private static double cross(P a, P b, P c) {
        return (b.x - a.x) * (c.z - b.z) - (b.z - a.z) * (c.x - b.x);
    }

    private static List<P> half(List<P> sorted) {
        List<P> h = new ArrayList<>();
        for (P p : sorted) {
            while (h.size() >= 2 && cross(h.get(h.size() - 2), h.get(h.size() - 1), p) <= 0) {
                h.remove(h.size() - 1);
            }
            h.add(p);
        }
        h.remove(h.size() - 1);
        return h;
    }

    private static boolean fair(List<P> ps) {
        if (ps.size() < 4 || ps.size() > 16) return true;
        List<P> sorted = new ArrayList<>(ps);
        sorted.sort(Comparator.comparingDouble(P::x).thenComparingDouble(P::z));
        List<P> h = half(sorted);
        Collections.reverse(sorted);
        h.addAll(half(sorted));
        if (ps.size() >= 5 && h.contains(ps.get(0))) return false;
        int m = h.size();
        for (int i = 0; i < m; i++) {
            P a = h.get(i), b = h.get((i + 1) % m), c = h.get((i + 2) % m);
            double dot = (b.x - a.x) * (c.x - b.x) + (b.z - a.z) * (c.z - b.z);
            if (2 * cross(a, b, c) < dot) return false;
        }
        return true;
    }

    private static final class Seq {
        private long state;

        Seq(long seed) {
            state = seed;
        }

        double next() {
            return unit(state += G);
        }
    }

    private static double unit(long x) {
        x = (x ^ (x >>> 30)) * 0xbf58476d1ce4e5b9L;
        x = (x ^ (x >>> 27)) * 0x94d049bb133111ebL;
        return ((x ^ (x >>> 31)) >>> 11) * 0x1.0p-52 - 1;
    }

    private static byte[] bytes(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    private static MessageDigest sha() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new AssertionError(e);
        }
    }

    private static long key(byte[] root, String label) {
        MessageDigest d = sha();
        d.update(root);
        return ByteBuffer.wrap(d.digest(bytes(label))).getLong();
    }
}
