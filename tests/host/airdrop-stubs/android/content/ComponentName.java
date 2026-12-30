// SPDX-License-Identifier: GPL-3.0-or-later

package android.content;

public final class ComponentName {
    private final Class<?> of;

    public ComponentName(Object c, Class<?> of) { this.of = of; }

    public String getShortClassName() { return "." + of.getSimpleName(); }
}
