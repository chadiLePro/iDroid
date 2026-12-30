// SPDX-License-Identifier: GPL-3.0-or-later

package main

import (
	"os"
	"path/filepath"
	"strings"
	"testing"
)

func TestSettleInstalls(t *testing.T) {
	root := t.TempDir()
	if err := settleInstalls(root); err != nil { // nothing was ever installed
		t.Fatal(err)
	}
	apps := filepath.Join(root, "private/var/containers/Bundle/Application")
	trans := filepath.Join(root, "private/var/mobile/Library/iDroidInstallTransactions")
	inbox := filepath.Join(root, "private/var/mobile/Media/iDroidInbox")
	put := func(path, text string) {
		t.Helper()
		if err := os.MkdirAll(filepath.Dir(path), 0755); err != nil {
			t.Fatal(err)
		}
		if err := os.WriteFile(path, []byte(text), 0644); err != nil {
			t.Fatal(err)
		}
	}
	is := func(path, text string) {
		t.Helper()
		if b, err := os.ReadFile(path); err != nil || !strings.HasPrefix(string(b), text) {
			t.Fatalf("%s: %q, %v", path, b, err)
		}
	}
	journal := func(id, old, container string) {
		t.Helper()
		put(filepath.Join(root, "private/var/idroid/install-jobs", id), "")
		if err := os.MkdirAll(filepath.Join(trans, id, "input/Payload"), 0755); err != nil {
			t.Fatal(err)
		}
		if err := writePlist(filepath.Join(trans, id, ".install.plist"), map[string]any{
			"old": old, "next": "New.app", "id": "a.b", "container": container, "registered": old != ""}); err != nil {
			t.Fatal(err)
		}
	}
	// A new app that was moved in; an update whose old app was set aside; one not yet moved.
	journal("new", "", "A")
	put(filepath.Join(apps, "A/New.app/x"), "new")
	put(filepath.Join(apps, "A/meta"), "m")
	journal("update", "Old.app", "B")
	put(filepath.Join(apps, "B/New.app/x"), "new")
	put(filepath.Join(trans, "update/.previous/x"), "old")
	journal("early", "Old.app", "C")
	put(filepath.Join(apps, "C/Old.app/x"), "old")
	put(filepath.Join(trans, "early/input/Payload/New.app/x"), "new")
	// Finished, waiting, another tool's drop, and a container outside the apps.
	journal("done", "", "D")
	put(filepath.Join(apps, "D/New.app/x"), "new")
	put(filepath.Join(trans, "done/.committed"), "")
	put(filepath.Join(root, "private/var/idroid/install-jobs/queued"), "")
	put(filepath.Join(inbox, "queued/Payload/New.app/x"), "new")
	put(filepath.Join(inbox, "other/Payload/New.app/x"), "new")
	for range 2 { // and again after a boot that did not get to the installer
		if err := settleInstalls(root); err != nil {
			t.Fatal(err)
		}
		is(filepath.Join(trans, "new/input/Payload/New.app/x"), "new")
		is(filepath.Join(apps, "B/Old.app/x"), "old")
		is(filepath.Join(apps, "C/Old.app/x"), "old")
		is(filepath.Join(apps, "D/New.app/x"), "new")
		is(filepath.Join(inbox, ".results/new"), "failed\n")
		is(filepath.Join(inbox, ".results/update"), "restored\n")
		is(filepath.Join(inbox, ".results/early"), "restored\n")
		is(filepath.Join(inbox, ".results/queued"), "failed\n")
		for _, path := range []string{filepath.Join(apps, "A/New.app"), filepath.Join(apps, "B/New.app"),
			filepath.Join(trans, "update/.previous"), filepath.Join(inbox, ".results/done"),
			filepath.Join(inbox, ".results/other")} {
			if !noEntry(path) {
				t.Fatal(path)
			}
		}
		for _, id := range []string{"new", "update", "early"} {
			is(filepath.Join(trans, id, ".rolled-back"), "")
		}
	}
	journal("outside", "", "../../x")
	if err := settleInstalls(root); err == nil {
		t.Fatal("a container outside the apps")
	}
}
