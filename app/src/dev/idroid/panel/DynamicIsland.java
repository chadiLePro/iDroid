// SPDX-License-Identifier: GPL-3.0-or-later
package dev.idroid.panel;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/**
 * The Dynamic Island, an option of Settings. On iOS 27 SpringBoard asks MobileGestalt two
 * things: DeviceSupportsDynamicIsland (CacheExtra key YlEtTtHlNesRBMal1CqRaA) and the
 * ArtworkTraits' ArtworkDeviceSubType (oPeik/9e8lQWMszEjbPzng; 2556 is the iPhone 14 Pro's).
 * MobileGestalt's keys are the first 22 characters of base64(md5("MGCopyAnswer" + name)).
 * It keeps its answers in a cache that it rebuilds only for a new build or, here, a new
 * display (kernel/main.cpp), so with the option on both answers are put into the cache
 * before launchd starts; with it off, a changed cache is removed for MobileGestalt to make
 * again. The first boot after the cache is made (setup, or a display change) shows the notch.
 *
 * The edit leaves the cache's bytes as they are and appends what changes: new objects after
 * the others, the dictionaries that change copied with their new entries, the references of
 * their parents pointed at the copies, and the offset table written again. A shared integer
 * (main-screen-height is the subtype's number) keeps its other users.
 */
final class DynamicIsland {
    static final String ENABLED = "dynamic_island";
    static final long ISLAND = 2556;
    static final String TRAITS = "oPeik/9e8lQWMszEjbPzng";        // ArtworkTraits
    static final String SUBTYPE = "ArtworkDeviceSubType";
    static final String SUPPORTS = "YlEtTtHlNesRBMal1CqRaA";      // DeviceSupportsDynamicIsland
    private static final String CACHE = "private/var/containers/Shared/SystemGroup/"
            + "systemgroup.com.apple.mobilegestaltcache/Library/Caches/com.apple.MobileGestalt.plist";

    private DynamicIsland() {}

    /** What was done, for the log. */
    static String apply(File root, boolean on) {
        File cache = new File(root, CACHE);
        if (!cache.isFile()) return "no MobileGestalt cache yet";
        try {
            Plist p = new Plist(Files.readAllBytes(cache.toPath()));
            int extra = p.dictValue(p.top, "CacheExtra");
            int traits = p.dictValue(extra, TRAITS);
            long subtype = p.integer(p.dictValue(traits, SUBTYPE));
            int supportsRef = p.find(extra, SUPPORTS);
            Boolean supports = supportsRef < 0 ? null : p.bool(p.ref(supportsRef));
            String state = "subtype " + subtype + ", supports " + supports;
            boolean changed = subtype == ISLAND || Boolean.TRUE.equals(supports);
            if (!on) {
                if (!changed) return "off";
                return cache.delete() ? "off, cache removed (" + state + ")" : "could not remove the cache";
            }
            if (subtype == ISLAND && Boolean.TRUE.equals(supports)) return "already on";
            int newTraits = p.copyDict(traits, SUBTYPE, p.addInteger(ISLAND));
            int newExtra = p.copyDict(extra, TRAITS, newTraits);
            newExtra = p.setInCopy(newExtra, SUPPORTS, p.addTrue());
            int newTop = p.copyDict(p.top, "CacheExtra", newExtra);
            write(cache, p.build(newTop));
            return "on (was " + state + ")";
        } catch (IOException | RuntimeException e) {
            return "left as it is: " + e.getMessage();
        }
    }

    private static void write(File cache, byte[] out) throws IOException {
        File tmp = new File(cache.getPath() + ".island");
        try (FileOutputStream f = new FileOutputStream(tmp)) {
            f.write(out);
            f.getFD().sync();
        }
        if (!tmp.renameTo(cache)) {
            tmp.delete();
            throw new IOException("rename failed");
        }
    }

    /** As much of bplist00 as reading a few answers and appending changed ones needs. */
    static final class Plist {
        private final byte[] b;
        private final int offSize, refSize, count;
        final int top;
        private final long table;
        // Objects to append, by index from count on; a dictionary is kept as its entries
        // until build writes it, so that one copied dictionary can take more entries.
        private final List<Object> added = new ArrayList<>();

        Plist(byte[] b) {
            this.b = b;
            if (b.length < 40 || !new String(b, 0, 8, StandardCharsets.US_ASCII).equals("bplist00"))
                throw new IllegalArgumentException("not a binary plist");
            int t = b.length - 32;
            offSize = b[t + 6] & 0xff;
            refSize = b[t + 7] & 0xff;
            long n = be(t + 8, 8), tp = be(t + 16, 8);
            table = be(t + 24, 8);
            if (offSize < 1 || offSize > 8 || refSize < 1 || refSize > 8 || n <= 0 || n > Integer.MAX_VALUE
                    || tp >= n || table < 8 || table + n * offSize > t)
                throw new IllegalArgumentException("bad trailer");
            count = (int) n;
            top = (int) tp;
        }

        private long be(int at, int n) {
            if (at < 0 || at + n > b.length) throw new IllegalArgumentException("out of range");
            long v = 0;
            for (int i = 0; i < n; i++) v = v << 8 | (b[at + i] & 0xff);
            return v;
        }

        private int offset(int index) {
            if (index < 0 || index >= count) throw new IllegalArgumentException("bad reference");
            long at = be((int) (table + (long) index * offSize), offSize);
            if (at < 8 || at >= table) throw new IllegalArgumentException("bad offset");
            return (int) at;
        }

        int ref(int at) {
            long r = be(at, refSize);
            if (r >= count) throw new IllegalArgumentException("bad reference");
            return (int) r;
        }

        private long[] length(int at) {
            int low = b[at] & 0x0f;
            if (low != 0x0f) return new long[]{low, at + 1};
            int marker = b[at + 1] & 0xff;
            if ((marker & 0xf0) != 0x10) throw new IllegalArgumentException("bad length");
            int n = 1 << (marker & 0x0f);
            return new long[]{be(at + 2, n), at + 2 + n};
        }

        long integer(int index) {
            int at = offset(index);
            if ((b[at] & 0xf0) != 0x10) throw new IllegalArgumentException("not an integer");
            int n = 1 << (b[at] & 0x0f);
            if (n > 8) throw new IllegalArgumentException("integer too wide");
            return be(at + 1, n);
        }

        Boolean bool(int index) {
            int m = b[offset(index)] & 0xff;
            return m == 0x09 ? Boolean.TRUE : m == 0x08 ? Boolean.FALSE : null;
        }

        private String string(int index) {
            int at = offset(index);
            int kind = b[at] & 0xf0;
            long[] l = length(at);
            if (kind == 0x50) return new String(b, (int) l[1], (int) l[0], StandardCharsets.US_ASCII);
            if (kind == 0x60) return new String(b, (int) l[1], (int) l[0] * 2, StandardCharsets.UTF_16BE);
            return null;
        }

        /** A dictionary's keys and values, as object indices. */
        private long[][] entries(int dict) {
            int at = offset(dict);
            if ((b[at] & 0xf0) != 0xd0) throw new IllegalArgumentException("not a dictionary");
            long[] l = length(at);
            int n = (int) l[0], start = (int) l[1];
            long[][] e = new long[2][n];
            for (int i = 0; i < n; i++) {
                e[0][i] = ref(start + i * refSize);
                e[1][i] = ref(start + (n + i) * refSize);
            }
            return e;
        }

        /** Where the reference to {@code key}'s value is in {@code dict}, or -1. */
        int find(int dict, String key) {
            int at = offset(dict);
            if ((b[at] & 0xf0) != 0xd0) throw new IllegalArgumentException("no dictionary for " + key);
            long[] l = length(at);
            int n = (int) l[0], start = (int) l[1];
            for (int i = 0; i < n; i++)
                if (key.equals(string(ref(start + i * refSize)))) return start + (n + i) * refSize;
            return -1;
        }

        int dictValue(int dict, String key) {
            int at = find(dict, key);
            if (at < 0) throw new IllegalArgumentException("no " + key);
            return ref(at);
        }

        private int add(Object o) {
            added.add(o);
            return count + added.size() - 1;
        }

        int addInteger(long v) {
            byte[] o = new byte[9];
            o[0] = 0x13;
            for (int i = 0; i < 8; i++) o[1 + i] = (byte) (v >>> (56 - 8 * i));
            return add(o);
        }

        int addTrue() { return add(new byte[]{0x09}); }

        private int addString(String s) {
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            byte[] a = s.getBytes(StandardCharsets.US_ASCII);
            header(o, 0x50, a.length);
            o.write(a, 0, a.length);
            return add(o.toByteArray());
        }

        /** A copy of {@code dict} with {@code key} set to the object {@code value}. */
        int copyDict(int dict, String key, int value) {
            long[][] e = entries(dict);
            List<long[]> list = new ArrayList<>();
            for (int i = 0; i < e[0].length; i++) list.add(new long[]{e[0][i], e[1][i]});
            int i = add(list);
            return setInCopy(i, key, value);
        }

        /** Sets {@code key} in a dictionary that copyDict made. */
        @SuppressWarnings("unchecked")
        int setInCopy(int copy, String key, int value) {
            List<long[]> list = (List<long[]>) added.get(copy - count);
            for (long[] kv : list)
                if (kv[0] < count && key.equals(string((int) kv[0]))) {
                    kv[1] = value;
                    return copy;
                }
            list.add(new long[]{addString(key), value});
            return copy;
        }

        private static void header(ByteArrayOutputStream o, int kind, long n) {
            if (n < 15) {
                o.write(kind | (int) n);
                return;
            }
            o.write(kind | 0x0f);
            int w = n < 0x100 ? 0 : n < 0x10000 ? 1 : 2;
            o.write(0x10 | w);
            for (int i = (1 << w) - 1; i >= 0; i--) o.write((int) (n >>> (8 * i)));
        }

        @SuppressWarnings("unchecked")
        byte[] build(int newTop) {
            int n = count + added.size();
            if (refSize < 8 && n > (1L << (8 * refSize)))
                throw new IllegalStateException("no room for more objects");
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            o.write(b, 0, (int) table);
            long[] offsets = new long[added.size()];
            for (int i = 0; i < added.size(); i++) {
                offsets[i] = o.size();
                Object a = added.get(i);
                if (a instanceof byte[]) {
                    byte[] x = (byte[]) a;
                    o.write(x, 0, x.length);
                    continue;
                }
                List<long[]> list = (List<long[]>) a;
                header(o, 0xd0, list.size());
                for (int part = 0; part < 2; part++)
                    for (long[] kv : list)
                        for (int k = refSize - 1; k >= 0; k--) o.write((int) (kv[part] >>> (8 * k)));
            }
            long newTable = o.size();
            int newOff = offSize;
            while (newOff < 8 && newTable >= (1L << (8 * newOff))) newOff++;
            for (int i = 0; i < n; i++) {
                long v = i < count ? offset(i) : offsets[i - count];
                for (int k = newOff - 1; k >= 0; k--) o.write((int) (v >>> (8 * k)));
            }
            o.write(b, b.length - 32, 6);
            o.write(newOff);
            o.write(refSize);
            for (long v : new long[]{n, newTop, newTable})
                for (int k = 7; k >= 0; k--) o.write((int) (v >>> (8 * k)));
            return o.toByteArray();
        }
    }
}
