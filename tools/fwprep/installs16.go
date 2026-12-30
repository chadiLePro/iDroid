// SPDX-License-Identifier: GPL-3.0-or-later

package main

import (
	"errors"
	"fmt"
	"os"
	"path/filepath"
	"strings"

	"github.com/blacktop/go-plist"
)

const installsInterrupted = "Installation was interrupted by a restart. Install the IPA again."

func realDir(path string) bool {
	st, err := os.Lstat(path)
	return err == nil && st.IsDir()
}

func noEntry(path string) bool {
	_, err := os.Lstat(path)
	return os.IsNotExist(err)
}

func regularFile(path string) bool {
	st, err := os.Lstat(path)
	return err == nil && st.Mode().IsRegular()
}

func moveDir(from, to string) error {
	if !realDir(from) || !noEntry(to) {
		return fmt.Errorf("cannot move %s to %s", from, to)
	}
	return os.Rename(from, to)
}

func appBundleName(name string) bool {
	return name == filepath.Base(name) && strings.HasSuffix(name, ".app") && !strings.HasPrefix(name, ".")
}

// settleInstalls ends the IPA installations that a restart cut short, before iOS 16 starts. The
// guest's installer would do so while iOS starts, each with a rebuild of the LaunchServices
// database (94 s on a phone) that the Home Screen waits for. It does what the installer's
// restoreInstall does to the files (guest/installer/install_transaction.h), and leaves the marks
// with which the installer only throws the entry away.
func settleInstalls(root string) error {
	inbox := filepath.Join(root, "private/var/mobile/Media/iDroidInbox")
	transactions := filepath.Join(root, "private/var/mobile/Library/iDroidInstallTransactions")
	var failed []error
	for _, dir := range []string{transactions, inbox} {
		if !realDir(dir) {
			continue
		}
		entries, err := os.ReadDir(dir)
		if err != nil {
			return err
		}
		for _, e := range entries {
			if !e.IsDir() || strings.HasPrefix(e.Name(), ".") || strings.HasSuffix(e.Name(), ".part") {
				continue
			}
			entry := filepath.Join(dir, e.Name())
			// Only a job of the app's own list has a receipt; the rest stays the installer's.
			if !regularFile(filepath.Join(root, "private/var/idroid/install-jobs", e.Name())) {
				continue
			}
			state := "failed"
			if dir == transactions {
				if regularFile(filepath.Join(entry, ".committed")) {
					continue
				}
				if journal := filepath.Join(entry, ".install.plist"); !noEntry(journal) {
					if state, err = rollBackInstall(root, entry, journal); err != nil {
						failed = append(failed, err)
						continue
					}
				} else if !noEntry(filepath.Join(entry, ".previous")) {
					continue
				}
			}
			results := filepath.Join(inbox, ".results")
			if err := os.MkdirAll(results, 0700); err != nil {
				return err
			}
			if err := writeFileAtomic(filepath.Join(results, e.Name()), []byte(state+"\n"+installsInterrupted)); err != nil {
				failed = append(failed, err)
			}
		}
	}
	return errors.Join(failed...)
}

func rollBackInstall(root, entry, journal string) (string, error) {
	b, err := os.ReadFile(journal)
	if err != nil {
		return "", err
	}
	var record map[string]any
	if _, err := plist.Unmarshal(b, &record); err != nil {
		return "", fmt.Errorf("%s: %w", journal, err)
	}
	var j struct{ Old, Next, Container string }
	for key, field := range map[string]*string{"old": &j.Old, "next": &j.Next, "container": &j.Container} {
		text, ok := record[key].(string)
		if !ok {
			return "", fmt.Errorf("%s: no %q", journal, key)
		}
		*field = text
	}
	state := "failed"
	if j.Old != "" {
		state = "restored"
	}
	mark := filepath.Join(entry, ".rolled-back")
	if regularFile(mark) {
		return state, nil
	}
	dir := filepath.Join(root, "private/var/containers/Bundle/Application", j.Container)
	payload := filepath.Join(entry, "input/Payload")
	if j.Container == "" || j.Container != filepath.Base(j.Container) || strings.HasPrefix(j.Container, ".") ||
		!appBundleName(j.Next) || (j.Old != "" && !appBundleName(j.Old)) || !realDir(dir) || !realDir(payload) {
		return "", fmt.Errorf("%s: not an installation that can be undone", entry)
	}
	backup := filepath.Join(entry, ".previous")
	next, original := filepath.Join(dir, j.Next), filepath.Join(dir, j.Old)
	switch {
	case j.Old != "" && noEntry(backup):
		// Before the old app was set aside, or after it came back.
		if !realDir(original) {
			return "", fmt.Errorf("%s: the previous app is missing", entry)
		}
	case j.Old == "" && !noEntry(backup), j.Old != "" && !realDir(backup):
		return "", fmt.Errorf("%s: unexpected previous app", entry)
	default:
		if src := filepath.Join(payload, j.Next); noEntry(src) {
			if !noEntry(next) {
				if err := moveDir(next, src); err != nil {
					return "", err
				}
			}
		} else if !noEntry(next) {
			return "", fmt.Errorf("%s: the new app is there twice", entry)
		}
		if j.Old != "" {
			if err := moveDir(backup, original); err != nil {
				return "", err
			}
		}
	}
	return state, writeFileAtomic(mark, nil)
}
