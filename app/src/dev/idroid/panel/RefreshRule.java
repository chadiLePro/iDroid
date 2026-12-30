// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

/** At what rate the CPU is asked to finish iOS 16's pictures while Android moves the screen's rate about. */
final class RefreshRule {
    private RefreshRule() { }

    /**
     * iOS 16 draws at `wantedHz` whatever the screen does, so a screen that drops for a moment (a
     * finger lifted, a quiet picture) leaves it as much to do for each picture: asked to be done
     * later, the CPU slows down and the pictures come late. Only a cap that Android tells of
     * (battery saver, heat) is taken; with one, or where nothing was asked for, the screen's own.
     */
    static float paceHz(boolean capped, float screenHz, int wantedHz) {
        return capped || wantedHz <= 0 ? screenHz : Math.max(screenHz, wantedHz);
    }
}
