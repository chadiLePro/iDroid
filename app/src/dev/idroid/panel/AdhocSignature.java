// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;

/**
 * Makes the signatures of an IPA's programs ad-hoc ones, as the installer in iOS signs those that
 * have none (guest/installer/adhoc_sign.h). It keeps a signature that has keychain entitlements,
 * and with it the developer's certificates: iOS 16's installd does not come back from checking
 * those here, for each scan of the apps there is. Only the certificates (the CMS blob) go, and the
 * code directories say ad-hoc; hashes, entitlements and code stay, encrypted code as well, which
 * the installer refuses.
 */
final class AdhocSignature {
    private static final int LC_CODE_SIGNATURE = 0x1d;
    private static final int SUPER_BLOB = 0xfade0cc0, CODE_DIRECTORY = 0xfade0c02, CMS_BLOB = 0xfade0b01;
    private static final int CMS_SLOT = 0x10000, ADHOC = 2;
    private static final int MOST_COMMANDS = 1 << 20, MOST_SIGNATURE = 1 << 27;

    private AdhocSignature() { }

    /** Every program under `dir`; links are left alone. How many were changed. */
    static int all(File dir) throws IOException {
        int[] changed = {0};
        Files.walkFileTree(dir.toPath(), new SimpleFileVisitor<Path>() {
            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) throws IOException {
                if (attributes.isRegularFile() && attributes.size() >= 32 && file(file.toFile())) ++changed[0];
                return FileVisitResult.CONTINUE;
            }
        });
        return changed[0];
    }

    static boolean file(File path) throws IOException {
        try (RandomAccessFile f = new RandomAccessFile(path, "rw")) {
            long size = f.length();
            if (size < 32) return false;
            int magic = f.readInt();
            if (magic == 0xcffaedfe) return slice(f, 0, size);
            boolean wide = magic == 0xcafebabf;
            if (magic != 0xcafebabe && !wide) return false;
            int count = f.readInt();
            if (count <= 0 || count > 32) return false;  // (a Java class has the same magic)
            boolean changed = false;
            for (int i = 0; i < count; ++i) {
                long entry = 8L + (long) i * (wide ? 32 : 20);
                if (entry + (wide ? 32 : 20) > size) return changed;
                f.seek(entry + 8);
                long at = wide ? f.readLong() : f.readInt() & 0xffffffffL;
                long length = wide ? f.readLong() : f.readInt() & 0xffffffffL;
                if (at < 0 || length < 32 || at > size || length > size - at) continue;
                f.seek(at);
                if (f.readInt() == 0xcffaedfe) changed |= slice(f, at, length);
            }
            return changed;
        }
    }

    private static boolean slice(RandomAccessFile f, long at, long size) throws IOException {
        ByteBuffer header = read(f, at, 32).order(ByteOrder.LITTLE_ENDIAN);
        int count = header.getInt(16), length = header.getInt(20);
        if (length < 0 || length > MOST_COMMANDS || length > size - 32) return false;
        ByteBuffer commands = read(f, at + 32, length).order(ByteOrder.LITTLE_ENDIAN);
        for (int i = 0, p = 0; i < count && p <= length - 8; ++i) {
            int command = commands.getInt(p), n = commands.getInt(p + 4);
            if (n < 8 || n > length - p) return false;
            if (command == LC_CODE_SIGNATURE && n >= 16) {
                long offset = commands.getInt(p + 8) & 0xffffffffL, bytes = commands.getInt(p + 12) & 0xffffffffL;
                if (bytes < 12 || bytes > MOST_SIGNATURE || offset > size || bytes > size - offset) return false;
                ByteBuffer signature = read(f, at + offset, (int) bytes);
                if (!signature(signature)) return false;
                f.seek(at + offset);
                f.write(signature.array());
                return true;
            }
            p += n;
        }
        return false;
    }

    /** Changes a super blob (big-endian) that has certificates. */
    static boolean signature(ByteBuffer b) {
        int size = b.capacity();
        if (size < 12 || b.getInt(0) != SUPER_BLOB) return false;
        int count = b.getInt(8);
        if (count < 0 || count > (size - 12) / 8) return false;
        boolean certificates = false;
        for (int i = 0; i < count; ++i) {
            int slot = b.getInt(12 + 8 * i), at = b.getInt(16 + 8 * i);
            if (slot != CMS_SLOT || at < 0 || at > size - 8 || b.getInt(at) != CMS_BLOB) continue;
            int length = b.getInt(at + 4);
            if (length <= 8 || length > size - at) continue;
            b.putInt(at + 4, 8);
            for (int p = at + 8; p < at + length; ++p) b.put(p, (byte) 0);
            certificates = true;
        }
        if (!certificates) return false;
        for (int i = 0; i < count; ++i) {
            int at = b.getInt(16 + 8 * i);
            if (at < 0 || at > size - 44 || b.getInt(at) != CODE_DIRECTORY) continue;
            b.putInt(at + 12, b.getInt(at + 12) | ADHOC);
        }
        return true;
    }

    private static ByteBuffer read(RandomAccessFile f, long at, int length) throws IOException {
        byte[] bytes = new byte[length];
        f.seek(at);
        f.readFully(bytes);
        return ByteBuffer.wrap(bytes);
    }
}
