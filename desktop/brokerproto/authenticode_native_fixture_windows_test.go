//go:build windows && ember_authenticode_native_fixture

package brokerproto

import (
	"crypto/sha256"
	"encoding/hex"
	"os"
	"path/filepath"
	"strings"
	"testing"

	"golang.org/x/sys/windows"
)

func TestNativeMicrosoftFixtureVerifiedLeaf(t *testing.T) {
	path := os.Getenv("EMBER_QA_MICROSOFT_FIXTURE")
	pinHex := os.Getenv("EMBER_QA_MICROSOFT_CERT_DER_SHA256")
	root, err := knownProgramFiles()
	if err != nil || !validLocalImagePath(path) {
		t.Fatal("invalid Microsoft fixture path")
	}
	systemDir, err := windows.GetSystemDirectory()
	if err != nil {
		t.Fatal(err)
	}
	system := filepath.Clean(systemDir)
	allowed := false
	for _, p := range []string{
		filepath.Join(root, "PowerShell", "7", "pwsh.exe"),
		filepath.Join(system, "WindowsPowerShell", "v1.0", "powershell.exe"),
		filepath.Join(system, "notepad.exe"),
		filepath.Join(system, "cmd.exe"),
		filepath.Join(system, "msiexec.exe"),
	} {
		allowed = allowed || strings.EqualFold(path, p)
	}
	if !allowed {
		t.Fatal("file outside fixed Microsoft fixture list")
	}
	rawPin, err := hex.DecodeString(pinHex)
	if err != nil || len(rawPin) != sha256.Size {
		t.Fatal("missing independent Windows signer pin")
	}
	pin := [32]byte(rawPin)
	wpath, err := windows.UTF16PtrFromString(path)
	if err != nil {
		t.Fatal(err)
	}
	handle, err := windows.CreateFile(wpath, windows.GENERIC_READ, windows.FILE_SHARE_READ, nil, windows.OPEN_EXISTING, windows.FILE_FLAG_OPEN_REPARSE_POINT, 0)
	if err != nil {
		t.Fatal(err)
	}
	defer windows.CloseHandle(handle)
	var info windows.ByHandleFileInformation
	if windows.GetFileInformationByHandle(handle, &info) != nil || info.FileAttributes&(windows.FILE_ATTRIBUTE_REPARSE_POINT|windows.FILE_ATTRIBUTE_DIRECTORY) != 0 || !canonicalHandlePath(handle, path) {
		t.Fatal("fixture not canonical")
	}
	if err := verifyInstallerTrust(handle, path, pin, verifiedPrimaryLeaf); err != nil {
		t.Fatalf("native exact signer or Authenticode policy did not verify: %v", err)
	}
	// The match must genuinely come from the certificate comparison, not a
	// thumbprint presence check or an ignored pin.
	pin[0] ^= 1
	if err := verifyInstallerTrust(handle, path, pin, verifiedPrimaryLeaf); err == nil {
		t.Fatal("native signer unexpectedly accepted wrong DER SHA-256")
	}
}
