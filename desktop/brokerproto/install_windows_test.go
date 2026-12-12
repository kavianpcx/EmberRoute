//go:build windows

package brokerproto

import (
	"crypto/sha256"
	"errors"
	"testing"

	"golang.org/x/sys/windows"
)

func TestPinnedInstallerPreflightFailClosed(t *testing.T) {
	if err := (installerPreflight{}).verifyProcessImage(windows.CurrentProcess(), `C:\Program Files\EmberRoute\EmberRoute.exe`); !errors.Is(err, errInstallerIdentity) {
		t.Fatalf("missing pin/leaf provider did not close gate: %v", err)
	}
	leaf := []byte("synthetic-public-cert")
	pin := sha256.Sum256(leaf)
	if !matchesPublisher(pin, leaf) || matchesPublisher(pin, []byte("another certificate")) || matchesPublisher([32]byte{}, leaf) {
		t.Fatal("publisher pin accepted wrong bytes or rejected exact pin")
	}
}

func TestFixedInstallerPath(t *testing.T) {
	expected := `C:\Program Files\EmberRoute\EmberRoute.exe`
	root := `C:\Program Files`
	if !approvedInstallPath(expected, expected, root) {
		t.Fatal("rejected approved syntax")
	}
	for _, path := range []string{
		`C:\Program Files (x86)\EmberRoute\EmberRoute.exe`, `C:\Program Files\EmberRoute\Another.exe`,
		`C:\Program Files\EmberRoute\foo\..\EmberRoute.exe`, `\\server\Program Files\EmberRoute\EmberRoute.exe`,
	} {
		if approvedInstallPath(path, expected, root) {
			t.Errorf("accepted %q", path)
		}
	}
}

func TestInstallerACLPolicy(t *testing.T) {
	for _, tc := range []struct {
		sddl  string
		allow bool
	}{
		{"O:SYD:P(A;;FA;;;SY)(A;;FA;;;BA)(A;;FR;;;BU)", true},
		{"O:BUD:P(A;;FR;;;BU)", false},
		{"O:SYD:P(A;;FW;;;BU)", false},
		{"O:SYD:P(A;;GA;;;WD)", false},
		{"O:SYD:P(A;;SD;;;BU)", false},
		{"O:SY", false},
	} {
		sd, err := windows.SecurityDescriptorFromString(tc.sddl)
		if err != nil {
			t.Fatal(err)
		}
		if protectedInstallerACL(sd) != tc.allow {
			t.Errorf("incorrect ACL decision for %s", tc.sddl)
		}
	}
}
