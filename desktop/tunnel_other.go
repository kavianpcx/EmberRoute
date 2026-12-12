//go:build !windows

package main

func newPlatformTunnel() desktopSession { return nil }
