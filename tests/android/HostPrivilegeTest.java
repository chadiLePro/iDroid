// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

public final class HostPrivilegeTest {
    private static void check(boolean cond, String msg) {
        if (!cond) throw new AssertionError(msg);
    }

    public static void main(String[] args) {
        check(java.util.Arrays.equals(HostPrivilege.joinCommand("My Wi-Fi", "wpa2", "pass word"),
                new String[] {"/system/bin/cmd", "wifi", "connect-network", "My Wi-Fi", "wpa2", "pass word"}), "join");
        check(java.util.Arrays.equals(HostPrivilege.typesArguments(
                new Class<?>[] {int.class, int.class, long.class}, 7, 9L, "shell"), new Object[] {7, 0, 9L}), "set types");
        check(java.util.Arrays.equals(HostPrivilege.typesArguments(new Class<?>[] {int.class, String.class}, 1, 0,
                "shell"), new Object[] {1, "shell"}), "radio types");
        check(HostPrivilege.typesArguments(new Class<?>[] {android.os.IBinder.class}, 1, 0, "shell") == null, "other list");
        check(String.join(" ", HostPrivilege.bluetoothCommand(false)).equals("/system/bin/cmd bluetooth_manager disable")
                && HostPrivilege.bluetoothCommand(true)[2].equals("enable"), "the phone's Bluetooth switch");
        check(String.join(" ", HostPrivilege.startCommand()).equals("/system/bin/pm grant moe.shizuku.privileged.api "
                + "android.permission.WRITE_SECURE_SETTINGS"), "Shizuku's own start");
        check(HostPrivilege.joinCommand("Cafe", "open", "").length == 5, "join an open network");
        Object[] data = HostPrivilege.switchArguments(
                new Class<?>[] {int.class, int.class, boolean.class, String.class}, 7, true, "shell");
        if (!java.util.Arrays.equals(data, new Object[] {7, 0, true, "shell"})) throw new AssertionError("data switch");
        if (!java.util.Arrays.equals(HostPrivilege.switchArguments(
                new Class<?>[] {String.class, boolean.class}, -1, false, "shell"), new Object[] {"shell", false}))
            throw new AssertionError("Wi-Fi switch");
        if (HostPrivilege.switchArguments(new Class<?>[] {Object.class, boolean.class}, 1, true, "shell") != null
                || HostPrivilege.switchArguments(new Class<?>[] {String.class}, 1, true, "shell") != null)
            throw new AssertionError("unknown list");

        check(HostPrivilege.Mode.fromKey("off") == HostPrivilege.Mode.OFF, "mode off");
        check(HostPrivilege.Mode.fromKey("shizuku") == HostPrivilege.Mode.SHIZUKU, "mode shizuku");
        check(HostPrivilege.Mode.fromKey("root") == HostPrivilege.Mode.ROOT, "mode root");
        check(HostPrivilege.Mode.fromKey("auto") == HostPrivilege.Mode.AUTO, "mode auto");
        check(HostPrivilege.Mode.fromKey(null) == HostPrivilege.Mode.OFF, "mode default is opt-in off");

        check(!HostPrivilege.verifyRootHandshakeToken(""), "empty handshake token rejected");
        check(!HostPrivilege.verifyRootHandshakeToken("forged-token"), "forged handshake token rejected");
    }
}
