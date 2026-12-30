// SPDX-License-Identifier: GPL-3.0-or-later

//go:build !windows

package main

import "errors"

func freeBytes(string) (uint64, error) { return 0, errors.New("not on Windows") }
func freeMemory() uint64               { return 0 }
func battery() string                  { return "" }
