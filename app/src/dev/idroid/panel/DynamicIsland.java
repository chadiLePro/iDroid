// SPDX-License-Identifier: GPL-3.0-or-later
package dev.idroid.panel;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * The Dynamic Island, an option of Settings. SpringBoard shows it when MobileGestalt's
 * ArtworkTraits (CacheExtra key oPeik/9e8lQWMszEjbPzng) give an ArtworkDeviceSubType of a phone
 * that has one: 2556 is the iPhone 14 Pro's. MobileGestalt computes the traits once and keeps
 * them in its cache, which it rebuilds only for a new build or, here, a new display
 * (kernel/main.cpp). So with the option on, the cached subtype is changed before launchd
 * starts; with it off, a changed cache is removed for MobileGestalt to make again. The first
 * boot after the cache is made (setup, or a display change) shows the notch; the next shows the
 * island.
 *
 * The edit leaves the cache's bytes as they are but for one object reference: a new integer
 * object is appended after the others, the offset table is written again with it, and the
 * subtype's reference in the traits dictionary points to it. The old integer may be shared
 * with other answers (main-screen-height is the same number), which keep it.
 */
final class DynamicIsland {
    static final String ENABLED = "dynamic_island";
    static final long ISLAND = 2556;
    static final String TRAITS = "oPeik/9e8lQWMszEjbPzng";
    static final String SUBTYPE = "ArtworkDeviceSubType";
    private static final String CACHE = "private/var/containers/Shared/SystemGroup/"
            + "systemgroup.com.apple.mobilegestaltcache/Library/Caches/com.apple.MobileGestalt.plist";

    private DynamicIsland() {}

    /** What was done, for the log. */
    static String apply(File root, boolean on) {
        File cache = new File(root, CACHE);
        if (!cache.isFile()) return "no MobileGestalt cache yet";
        try {
            byte[] in = Files.readAllBytes(cache.toPath());
            Plist p = new Plist(in);
            long now = p.subtype();
            if (on) {
                if (now == ISLAND) return "already on";
                write(cache, p.withSubtype(ISLAND));
                return "on (was " + now + ")";
            }
            if (now != ISLAND) return "off";
            return cache.delete() ? "off, cache removed" : "could not remove the cache";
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

    /** As much of bplist00 as finding and changing one integer needs. */
    static final class Plist {
        private final byte[] b;
        private final int offSize, refSize;
        private final long count, top, table;
        private int refAt = -1;  // where the subtype's reference is, once found

        Plist(byte[] b) {
            this.b = b;
            if (b.length < 40 || !new String(b, 0, 8, StandardCharsets.US_ASCII).equals("bplist00"))
                throw new IllegalArgumentException("not a binary plist");
            int t = b.length - 32;
            offSize = b[t + 6] & 0xff;
            refSize = b[t + 7] & 0xff;
            count = be(t + 8, 8);
            top = be(t + 16, 8);
            table = be(t + 24, 8);
            if (offSize < 1 || offSize > 8 || refSize < 1 || refSize > 8 || count <= 0 || top >= count
                    || table < 8 || table + count * offSize > t)
                throw new IllegalArgumentException("bad trailer");
        }

        long subtype() {
            int extra = lookup(top, "CacheExtra");
            int traits = lookup(ref(extra), TRAITS);
            refAt = lookup(ref(traits), SUBTYPE);
            return integer(ref(refAt));
        }

        byte[] withSubtype(long v) {
            if (refAt < 0) subtype();
            long index = count;
            if (refSize < 8 && index >= (1L << (8 * refSize)))
                throw new IllegalStateException("no room for another object");
            int pos = (int) table;  // the new integer goes where the table was
            byte[] obj = {0x13, 0, 0, 0, 0, 0, 0, 0, 0};  // 8-byte integer
            for (int i = 0; i < 8; i++) obj[1 + i] = (byte) (v >>> (56 - 8 * i));
            long newTable = pos + obj.length;
            int newOff = offSize;
            while (newOff < 8 && newTable >= (1L << (8 * newOff))) newOff++;
            int n = (int) count + 1;
            byte[] out = new byte[(int) newTable + n * newOff + 32];
            System.arraycopy(b, 0, out, 0, pos);
            System.arraycopy(obj, 0, out, pos, obj.length);
            int o = (int) newTable;
            for (int i = 0; i < n; i++, o += newOff)
                put(out, o, newOff, i < count ? offset(i) : pos);
            // The trailer: five unused bytes and the sort version, then the sizes.
            System.arraycopy(b, b.length - 32, out, o, 6);
            out[o + 6] = (byte) newOff;
            out[o + 7] = (byte) refSize;
            put(out, o + 8, 8, n);
            put(out, o + 16, 8, top);
            put(out, o + 24, 8, newTable);
            put(out, refAt, refSize, index);
            return out;
        }

        private long be(int at, int n) {
            if (at < 0 || at + n > b.length) throw new IllegalArgumentException("out of range");
            long v = 0;
            for (int i = 0; i < n; i++) v = v << 8 | (b[at + i] & 0xff);
            return v;
        }

        private static void put(byte[] out, int at, int n, long v) {
            for (int i = n - 1; i >= 0; i--, v >>>= 8) out[at + i] = (byte) v;
        }

        private int offset(long index) {
            if (index < 0 || index >= count) throw new IllegalArgumentException("bad reference");
            long at = be((int) (table + index * offSize), offSize);
            if (at < 8 || at >= table) throw new IllegalArgumentException("bad offset");
            return (int) at;
        }

        private long ref(int at) { return be(at, refSize); }

        /** The length of the object at {@code at} and where its contents start. */
        private long[] length(int at) {
            int low = b[at] & 0x0f;
            if (low != 0x0f) return new long[]{low, at + 1};
            int marker = b[at + 1] & 0xff;
            if ((marker & 0xf0) != 0x10) throw new IllegalArgumentException("bad length");
            int n = 1 << (marker & 0x0f);
            return new long[]{be(at + 2, n), at + 2 + n};
        }

        private long integer(long index) {
            int at = offset(index);
            if ((b[at] & 0xf0) != 0x10) throw new IllegalArgumentException(SUBTYPE + " is not an integer");
            int n = 1 << (b[at] & 0x0f);
            if (n > 8) throw new IllegalArgumentException("integer too wide");
            return be(at + 1, n);
        }

        private String string(long index) {
            int at = offset(index);
            int kind = b[at] & 0xf0;
            long[] l = length(at);
            if (kind == 0x50) return new String(b, (int) l[1], (int) l[0], StandardCharsets.US_ASCII);
            if (kind == 0x60) return new String(b, (int) l[1], (int) l[0] * 2, StandardCharsets.UTF_16BE);
            return null;
        }

        /** Where, in a dictionary, the reference to {@code key}'s value is. */
        private int lookup(long dict, String key) {
            int at = offset(dict);
            if ((b[at] & 0xf0) != 0xd0) throw new IllegalArgumentException("no dictionary for " + key);
            long[] l = length(at);
            long n = l[0];
            int keys = (int) l[1];
            for (long i = 0; i < n; i++)
                if (key.equals(string(ref((int) (keys + i * refSize)))))
                    return (int) (keys + (n + i) * refSize);
            throw new IllegalArgumentException("no " + key);
        }
    }
}
