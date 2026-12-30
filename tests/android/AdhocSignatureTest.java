// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

import java.io.File;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.util.Arrays;

/** The certificates of an IPA's programs go; the rest of each file stays as it is. */
public final class AdhocSignatureTest {
    private static final int SIGNATURE = 0x400, DIRECTORY = 28, CMS = 100, END = 164;

    private static byte[] program(boolean certificates) {
        ByteBuffer b = ByteBuffer.allocate(SIGNATURE + END + 12).order(ByteOrder.LITTLE_ENDIAN);
        for (int i = 80; i < SIGNATURE; ++i) b.put(i, (byte) i);
        b.putInt(0, 0xfeedfacf).putInt(4, 0x0100000c).putInt(16, 2).putInt(20, 24);
        b.putInt(32, 0x2a).putInt(36, 8);  // some other command
        b.putInt(40, 0x1d).putInt(44, 16).putInt(48, SIGNATURE).putInt(52, END + 12);
        b.order(ByteOrder.BIG_ENDIAN);
        int s = SIGNATURE;
        b.putInt(s, 0xfade0cc0).putInt(s + 4, END).putInt(s + 8, 2);
        b.putInt(s + 12, 0).putInt(s + 16, DIRECTORY).putInt(s + 20, 0x10000).putInt(s + 24, CMS);
        b.putInt(s + DIRECTORY, 0xfade0c02).putInt(s + DIRECTORY + 4, 72).putInt(s + DIRECTORY + 12, 0x10000);
        b.putInt(s + CMS, 0xfade0b01).putInt(s + CMS + 4, certificates ? END - CMS : 8);
        if (certificates) for (int i = CMS + 8; i < END; ++i) b.put(s + i, (byte) 0x30);
        return b.array();
    }

    private static byte[] expected() {
        byte[] b = program(false);
        ByteBuffer.wrap(b).putInt(SIGNATURE + DIRECTORY + 12, 0x10002);
        return b;
    }

    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }

    public static void main(String[] args) throws Exception {
        File dir = Files.createTempDirectory("adhoc").toFile();
        File app = new File(dir, "A.app/PlugIns/B.appex");
        check(app.mkdirs(), "mkdirs");
        File one = new File(app, "B"), fat = new File(app, "F"), plain = new File(app, "P"), other = new File(app, "x.bin"),
                torn = new File(app, "torn"), outside = new File(dir, "outside");
        Files.write(one.toPath(), program(true));
        Files.write(plain.toPath(), program(false));
        Files.write(outside.toPath(), program(true));
        Files.createSymbolicLink(new File(app, "link").toPath(), outside.toPath());
        Files.write(other.toPath(), new byte[64]);
        Files.write(torn.toPath(), Arrays.copyOf(program(true), SIGNATURE + 40));
        int size = program(true).length;
        ByteBuffer f = ByteBuffer.allocate(0x1000 + size);
        f.putInt(0, 0xcafebabe).putInt(4, 2).putInt(16, 0x7fffff00).putInt(20, 64);  // a slice past the end
        f.putInt(36, 0x1000).putInt(40, size);
        f.position(0x1000);
        f.put(program(true));
        Files.write(fat.toPath(), f.array());
        check(AdhocSignature.all(new File(dir, "A.app")) == 2, "changed files");
        check(Arrays.equals(Files.readAllBytes(one.toPath()), expected()), "thin");
        byte[] b = Files.readAllBytes(fat.toPath());
        check(Arrays.equals(Arrays.copyOfRange(b, 0x1000, b.length), expected()), "fat");
        check(Arrays.equals(Arrays.copyOf(b, 0x1000), Arrays.copyOf(f.array(), 0x1000)), "fat header");
        check(Arrays.equals(Files.readAllBytes(plain.toPath()), program(false)), "already ad-hoc");
        check(Arrays.equals(Files.readAllBytes(outside.toPath()), program(true)), "through a link");
        check(torn.length() == SIGNATURE + 40, "torn");
        check(AdhocSignature.all(new File(dir, "A.app")) == 0, "again");
        try (java.util.stream.Stream<java.nio.file.Path> all = Files.walk(dir.toPath())) {
            all.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        }
    }
}
