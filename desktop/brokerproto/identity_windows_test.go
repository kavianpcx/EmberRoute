//go:build windows

package brokerproto

import (
	"crypto/rand"
	"encoding/hex"
	"errors"
	"testing"

	"golang.org/x/sys/windows"
)

func TestInstallerIdentityIsMandatory(t *testing.T) {
	if _, err := openOwnerPipe("", nil, nil); !errors.Is(err, errInstallerIdentity) {
		t.Fatalf("unexpected preflight: %v", err)
	}
	if err := verifyPipePeer(0, 0, true, nil); !errors.Is(err, errInstallerIdentity) {
		t.Fatalf("unexpected verify: %v", err)
	}
}

type fixtureDeny struct{}

func (fixtureDeny) verifyProcessImage(windows.Handle, string) error { return ErrPeer }

func TestInvalidPeerPreflight(t *testing.T) {
	if err := verifyLaunchProcess(windows.CurrentProcess(), windows.GetCurrentProcessId()+1, fixtureDeny{}); !errors.Is(err, ErrPeer) {
		t.Fatalf("accepted wrong PID: %v", err)
	}
	if err := verifyPipePeer(0, windows.CurrentProcess(), true, fixtureDeny{}); !errors.Is(err, ErrPeer) {
		t.Fatalf("accepted invalid pipe: %v", err)
	}
}

func TestPipeAndImageNamesBounded(t *testing.T) {
	if !pipeNamePattern.MatchString(`\\.\pipe\EmberRoute-00112233445566778899aabbccddeeff`) {
		t.Fatal("valid pipe rejected")
	}
	for _, invalid := range []string{`\\server\pipe\EmberRoute-00112233445566778899aabbccddeeff`, `\\.\pipe\EmberRoute-0011\test`, `\\.\pipe\other`} {
		if pipeNamePattern.MatchString(invalid) {
			t.Errorf("accepted %q", invalid)
		}
	}
	if !validLocalImagePath(`C:\Program Files\EmberRoute\EmberRoute.exe`) {
		t.Fatal("valid image rejected")
	}
	for _, invalid := range []string{`\\server\share\EmberRoute.exe`, `C:EmberRoute.exe`, `C:\Windows\..\EmberRoute.exe`, `C:\EmberRoute.exe:evil.exe`, `C:\helper.dll`} {
		if validLocalImagePath(invalid) {
			t.Errorf("accepted %q", invalid)
		}
	}
}

func TestNonElevatedOwnerPipeFirstInstance(t *testing.T) {
	owner, err := windows.GetCurrentProcessToken().GetTokenUser()
	if err != nil {
		t.Fatal(err)
	}
	var nonce [16]byte
	if _, err := rand.Read(nonce[:]); err != nil {
		t.Fatal(err)
	}
	name := `\\.\pipe\EmberRoute-` + hex.EncodeToString(nonce[:])
	handle, err := openOwnerPipe(name, owner.User.Sid, fixtureDeny{})
	if err != nil {
		t.Fatal(err)
	}
	defer windows.CloseHandle(handle)
	// This is an unconnected handle, never an RPC listener, and the identity
	// fixture denies all process verification. No second instance may open.
	second, err := openOwnerPipe(name, owner.User.Sid, fixtureDeny{})
	if err == nil {
		windows.CloseHandle(second)
		t.Fatal("opened duplicate first-instance pipe")
	}
}
