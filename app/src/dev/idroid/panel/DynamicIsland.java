// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/**
 * Turns iOS's own Dynamic Island on for the phone by editing the MobileGestalt cache so that
 * SpringBoard believes the panel is an iPhone 14 Pro-class display. iOS 16 shipped the island
 * for the 14 Pro, so with the right artwork sub-type the system renders the real island itself;
 * {@link IslandOverlay} only masks the Android camera cut-out to sit under it.
 *
 * <p>MobileGestalt keeps its answers in a {@code bplist00} binary property list under
 * {@code CacheExtra}. The relevant entries are the device-traits dictionary's
 * {@code ArtworkDeviceSubType} (the display's artwork size; 2556 is the 14 Pro's) and a sibling
 * capability flag. We rewrite the cache append-only: new objects are added at the end and the
 * dictionaries that lead to the changed values are copied with their references repointed, then
 * the whole file is rebuilt with a fresh offset table and trailer. Nothing of Apple's is bundled;
 * this is a clean-room writer for the public binary-plist format. Turning the island off simply
 * removes the cache, which iOS regenerates from the true device values on the next boot.
 */
final class DynamicIsland {
    /** Managed preference key for whether the island is wanted. */
    static final String ENABLED = "dynamic_island";

    private static final String CACHE =
            "private/var/containers/Shared/SystemGroup/systemgroup.com.apple.mobilegestaltcache"
                    + "/Library/Caches/com.apple.MobileGestalt.plist";

    /** The 14 Pro's artwork sub-type; the sentinel SpringBoard reads to lay out the island. */
    private static final long ISLAND_SUBTYPE = 2556;
    /** Plain-text keys in the cache's top dictionary and the device-traits dictionary. */
    private static final String CACHE_EXTRA = "CacheExtra";
    private static final String SUBTYPE = "ArtworkDeviceSubType";
    /** Hashed MobileGestalt keys (facts of the cache's layout): device traits, island support. */
    private static final String TRAITS = "oPeik/9e8lQWMszEjbPzng";
    private static final String SUPPORTS = "YlEtTtHlNesRBMal1CqRaA";

    private DynamicIsland() { }

    /**
     * Apply or clear the island at {@code root} (the iOS volume). Returns a short human-readable
     * status for the log; never throws, so a damaged cache can only leave the island off.
     */
    static String apply(File root, boolean enable) {
        File cache = new File(root, CACHE);
        if (!cache.isFile()) return "no MobileGestalt cache yet";
        try {
            Bplist plist = new Bplist(Files.readAllBytes(cache.toPath()));
            int extra = plist.value(plist.root, CACHE_EXTRA);
            int traits = plist.value(extra, TRAITS);
            long subtype = plist.asInteger(plist.value(traits, SUBTYPE));
            int supportsRef = plist.entry(extra, SUPPORTS);
            Boolean supports = supportsRef < 0 ? null : plist.asBool(plist.ref(supportsRef));
            String was = "sub-type " + subtype + ", supported " + supports;

            boolean alreadyOn = subtype == ISLAND_SUBTYPE && Boolean.TRUE.equals(supports);
            if (!enable) {
                if (!alreadyOn && subtype != ISLAND_SUBTYPE) return "off";
                return cache.delete() ? "off, cache removed (" + was + ")" : "could not remove the cache";
            }
            if (alreadyOn) return "already on";

            int newTraits = plist.copyDict(traits);
            plist.setInCopy(newTraits, SUBTYPE, plist.addInteger(ISLAND_SUBTYPE));
            int newExtra = plist.copyDict(extra);
            plist.setInCopy(newExtra, TRAITS, newTraits);
            plist.setInCopy(newExtra, SUPPORTS, plist.addTrue());
            int newRoot = plist.copyDict(plist.root);
            plist.setInCopy(newRoot, CACHE_EXTRA, newExtra);
            writeAtomically(cache, plist.build(newRoot));
            return "on (was " + was + ")";
        } catch (IOException | RuntimeException e) {
            return "left unchanged: " + e.getMessage();
        }
    }

    /** Write via a temporary sibling and rename, so a crash never leaves a half-written cache. */
    private static void writeAtomically(File target, byte[] bytes) throws IOException {
        File tmp = new File(target.getPath() + ".island");
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            out.write(bytes);
            out.getFD().sync();
        }
        if (!tmp.renameTo(target)) {
            tmp.delete();
            throw new IOException("could not replace the cache");
        }
    }

    /**
     * A minimal reader/append-editor for the public {@code bplist00} binary property-list format.
     * It reads integers, booleans, strings and dictionaries far enough to find the entries above,
     * and lets callers append new objects and copies of dictionaries; {@link #build} then serialises
     * the original object region unchanged followed by the appended objects, with a rebuilt offset
     * table and trailer.
     */
    static final class Bplist {
        private final byte[] bytes;
        private final int objectCount;
        private final int offsetSize;
        private final int refSize;
        private final long offsetTable;
        final int root;
        /** Appended objects: each is either a {@code byte[]} literal or a {@code List<long[]>} dict. */
        private final List<Object> added = new ArrayList<>();

        Bplist(byte[] b) {
            bytes = b;
            if (b.length < 40 || !"bplist00".equals(new String(b, 0, 8, java.nio.charset.StandardCharsets.US_ASCII)))
                throw new IllegalArgumentException("not a binary plist");
            int trailer = b.length - 32;
            offsetSize = b[trailer + 6] & 0xFF;
            refSize = b[trailer + 7] & 0xFF;
            long count = beUnsigned(trailer + 8, 8);
            long top = beUnsigned(trailer + 16, 8);
            offsetTable = beUnsigned(trailer + 24, 8);
            if (offsetSize < 1 || offsetSize > 8 || refSize < 1 || refSize > 8
                    || count <= 0 || count > Integer.MAX_VALUE || top >= count
                    || offsetTable < 8 || offsetTable + offsetSize * count > trailer)
                throw new IllegalArgumentException("bad trailer");
            objectCount = (int) count;
            root = (int) top;
        }

        private long beUnsigned(int at, int width) {
            if (at < 0 || at + width > bytes.length) throw new IllegalArgumentException("out of range");
            long v = 0;
            for (int i = 0; i < width; i++) v = (v << 8) | (bytes[at + i] & 0xFF);
            return v;
        }

        /** Byte offset of original object {@code index}. */
        private int offsetOf(int index) {
            if (index < 0 || index >= objectCount) throw new IllegalArgumentException("bad object index");
            long off = beUnsigned((int) (offsetTable + (long) index * offsetSize), offsetSize);
            if (off < 8 || off >= offsetTable) throw new IllegalArgumentException("bad object offset");
            return (int) off;
        }

        /** Read a reference (an object index) stored at byte {@code at}. */
        int ref(int at) {
            long r = beUnsigned(at, refSize);
            if (r >= objectCount) throw new IllegalArgumentException("bad reference");
            return (int) r;
        }

        /** {length, byteAfterHeader} for a collection/string object at byte {@code at}. */
        private long[] sizeAndBody(int at) {
            int low = bytes[at] & 0x0F;
            if (low != 0x0F) return new long[]{low, at + 1};
            int sizeMarker = bytes[at + 1] & 0xFF;
            if ((sizeMarker & 0xF0) != 0x10) throw new IllegalArgumentException("bad length prefix");
            int widthBytes = 1 << (sizeMarker & 0x0F);
            return new long[]{beUnsigned(at + 2, widthBytes), at + 2 + widthBytes};
        }

        long asInteger(int index) {
            int at = offsetOf(index);
            if ((bytes[at] & 0xF0) != 0x10) throw new IllegalArgumentException("not an integer");
            int width = 1 << (bytes[at] & 0x0F);
            if (width > 8) throw new IllegalArgumentException("integer too wide");
            return beUnsigned(at + 1, width);
        }

        Boolean asBool(int index) {
            int marker = bytes[offsetOf(index)] & 0xFF;
            if (marker == 0x09) return Boolean.TRUE;
            if (marker == 0x08) return Boolean.FALSE;
            return null;
        }

        private String string(int index) {
            int at = offsetOf(index);
            int type = bytes[at] & 0xF0;
            long[] sb = sizeAndBody(at);
            if (type == 0x50) return new String(bytes, (int) sb[1], (int) sb[0], java.nio.charset.StandardCharsets.US_ASCII);
            if (type == 0x60) return new String(bytes, (int) sb[1], (int) sb[0] * 2, java.nio.charset.StandardCharsets.UTF_16BE);
            return null;  // not a string key we recognise
        }

        /** Byte position of the value-reference for {@code key} in original dict {@code index}, or -1. */
        int entry(int index, String key) {
            int at = offsetOf(index);
            if ((bytes[at] & 0xF0) != 0xD0) throw new IllegalArgumentException("not a dictionary");
            long[] sb = sizeAndBody(at);
            int pairs = (int) sb[0];
            int keysAt = (int) sb[1];
            for (int i = 0; i < pairs; i++) {
                if (key.equals(string(ref(keysAt + i * refSize))))
                    return keysAt + (pairs + i) * refSize;
            }
            return -1;
        }

        /** The object index of {@code key}'s value in dict {@code index}; throws if missing. */
        int value(int index, String key) {
            int e = entry(index, key);
            if (e < 0) throw new IllegalArgumentException("missing key " + key);
            return ref(e);
        }

        /** The (key-ref, value-ref) pairs of original dict {@code index}, as object indices. */
        private List<long[]> dictPairs(int index) {
            int at = offsetOf(index);
            if ((bytes[at] & 0xF0) != 0xD0) throw new IllegalArgumentException("not a dictionary");
            long[] sb = sizeAndBody(at);
            int pairs = (int) sb[0];
            int keysAt = (int) sb[1];
            List<long[]> out = new ArrayList<>(pairs);
            for (int i = 0; i < pairs; i++)
                out.add(new long[]{ref(keysAt + i * refSize), ref(keysAt + (pairs + i) * refSize)});
            return out;
        }

        private int append(Object object) {
            added.add(object);
            return objectCount + added.size() - 1;
        }

        int addInteger(long v) {
            byte[] obj = new byte[9];
            obj[0] = 0x13;  // 8-byte integer, always valid and simple to emit
            for (int i = 0; i < 8; i++) obj[1 + i] = (byte) (v >>> (56 - i * 8));
            return append(obj);
        }

        int addTrue() {
            return append(new byte[]{0x09});
        }

        private int addString(String s) {
            byte[] ascii = s.getBytes(java.nio.charset.StandardCharsets.US_ASCII);
            ByteArrayOutputStream obj = new ByteArrayOutputStream();
            emitHeader(obj, 0x50, ascii.length);
            obj.write(ascii, 0, ascii.length);
            return append(obj.toByteArray());
        }

        /** Append a copy of original dict {@code index}, and return the new dict's object index. */
        int copyDict(int index) {
            return append(dictPairs(index));
        }

        /**
         * In an appended dict copy (from {@link #copyDict}), point {@code key} at {@code valueIndex},
         * adding the pair if the key is not already present. Keys are matched against the original
         * string objects the copy still references; appended keys are never re-read.
         */
        void setInCopy(int copyIndex, String key, int valueIndex) {
            @SuppressWarnings("unchecked")
            List<long[]> pairs = (List<long[]>) added.get(copyIndex - objectCount);
            for (long[] p : pairs) {
                if (p[0] < objectCount && key.equals(string((int) p[0]))) {
                    p[1] = valueIndex;
                    return;
                }
            }
            pairs.add(new long[]{addString(key), valueIndex});
        }

        private static void emitHeader(ByteArrayOutputStream out, int type, long length) {
            if (length < 0x0F) {
                out.write(type | (int) length);
                return;
            }
            out.write(type | 0x0F);
            int widthLog = length < 0x100 ? 0 : length < 0x10000 ? 1 : 2;
            out.write(0x10 | widthLog);
            for (int i = (1 << widthLog) - 1; i >= 0; i--) out.write((int) (length >>> (i * 8)));
        }

        /** Serialise the list with {@code newRoot} as the top object. */
        byte[] build(int newRoot) {
            int total = objectCount + added.size();
            if (refSize < 8 && total > (1L << (refSize * 8)))
                throw new IllegalStateException("too many objects for this reference width");

            ByteArrayOutputStream body = new ByteArrayOutputStream();
            body.write(bytes, 0, (int) offsetTable);  // header + every original object, untouched
            long[] newOffsets = new long[added.size()];
            for (int i = 0; i < added.size(); i++) {
                newOffsets[i] = body.size();
                Object object = added.get(i);
                if (object instanceof byte[]) {
                    byte[] literal = (byte[]) object;
                    body.write(literal, 0, literal.length);
                } else {
                    @SuppressWarnings("unchecked")
                    List<long[]> pairs = (List<long[]>) object;
                    emitHeader(body, 0xD0, pairs.size());
                    for (int col = 0; col < 2; col++)
                        for (long[] p : pairs)
                            for (int b = refSize - 1; b >= 0; b--) body.write((int) (p[col] >>> (b * 8)));
                }
            }

            long tableAt = body.size();
            int newOffsetSize = offsetSize;
            while (newOffsetSize < 8 && tableAt >= (1L << (newOffsetSize * 8))) newOffsetSize++;
            for (int i = 0; i < total; i++) {
                long off = i < objectCount ? offsetOf(i) : newOffsets[i - objectCount];
                for (int b = newOffsetSize - 1; b >= 0; b--) body.write((int) (off >>> (b * 8)));
            }

            body.write(new byte[6], 0, 6);
            body.write(newOffsetSize);
            body.write(refSize);
            for (long field : new long[]{total, newRoot, tableAt})
                for (int b = 7; b >= 0; b--) body.write((int) (field >>> (b * 8)));
            return body.toByteArray();
        }
    }
}
