//go:build windows

package brokerproto

import (
	"crypto/ed25519"
	"crypto/rand"
	"crypto/sha256"
	"crypto/x509"
	"math/big"
	"os"
	"path/filepath"
	"testing"
	"time"

	"golang.org/x/sys/windows"
)

type fixtureProvider struct {
	context uintptr
	der     []byte
}

func (f fixtureProvider) primaryContext(windows.Handle) (uintptr, error) { return f.context, nil }
func (f fixtureProvider) copyContext(uintptr) ([]byte, error)            { return f.der, nil }

func TestExactVerifiedLeafPolicy(t *testing.T) {
	pub, key, err := ed25519.GenerateKey(rand.Reader)
	if err != nil {
		t.Fatal(err)
	}
	template := &x509.Certificate{SerialNumber: big.NewInt(1), NotBefore: time.Now().Add(-time.Hour), NotAfter: time.Now().Add(time.Hour)}
	der, err := x509.CreateCertificate(rand.Reader, template, template, pub, key)
	if err != nil {
		t.Fatal(err)
	}
	leaf, err := readPrimaryLeaf(fixtureProvider{1, der}, windows.Handle(1))
	if err != nil || !matchesPublisher(sha256.Sum256(der), leaf) {
		t.Fatalf("exact fixture refused: %v", err)
	}
	for _, f := range []fixtureProvider{{0, der}, {1, nil}, {1, []byte("invalid certificate")}, {1, make([]byte, maxLeafSize+1)}} {
		if _, err := readPrimaryLeaf(f, windows.Handle(1)); err == nil {
			t.Fatal("accepted invalid certificate fixture")
		}
	}
	if _, err := verifiedPrimaryLeaf(0); err == nil {
		t.Fatal("missing native trust state accepted")
	}
	if _, err := verifiedPrimaryLeaf(windows.InvalidHandle); err == nil {
		t.Fatal("invalid native trust state accepted")
	}
}

func TestPrimarySignatureUnambiguous(t *testing.T) {
	for _, bad := range []windows.WinTrustSignatureSettings{{VerifiedSigIndex: 1}, {SecondarySigs: 1}, {SecondarySigs: ^uint32(0)}} {
		if onlyPrimarySignature(bad) {
			t.Fatal("accepted ambiguous or unconfirmed signature")
		}
	}
	if !onlyPrimarySignature(windows.WinTrustSignatureSettings{}) {
		t.Fatal("primary-only signature rejected")
	}
}

func TestKnownProgramFilesSource(t *testing.T) {
	for _, path := range []string{`\\server\share`, `C:Program Files`, `C:\`, `C:\Users\..\Program Files`, `C:\Program Files:stream`} {
		if validKnownProgramFiles(path) {
			t.Errorf("accepted %q", path)
		}
	}
	root, err := knownProgramFiles()
	if err != nil || !validKnownProgramFiles(root) {
		t.Fatalf("Windows Known Folder missing: %v", err)
	}
	if _, err := newInstallerPreflight(installedUI, [32]byte{}); err == nil {
		t.Fatal("accepted missing public pin")
	}
	if _, err := newInstallerPreflight(installedRole("other.exe"), [32]byte{1}); err == nil {
		t.Fatal("accepted unknown installer role")
	}
	p, err := newInstallerPreflight(installedUI, [32]byte{1})
	if err != nil || p.expectedPath != filepath.Join(root, "EmberRoute", "EmberRoute.exe") || p.approvedLeaf == nil {
		t.Fatalf("internal path construction failed: %v", err)
	}
}

func TestNativeWinTrustRefusesUnsignedFile(t *testing.T) {
	path := filepath.Join(t.TempDir(), "Unsigned-fixture.exe")
	if err := os.WriteFile(path, []byte("synthetic input: not executable"), 0600); err != nil {
		t.Fatal(err)
	}
	p, err := windows.UTF16PtrFromString(path)
	if err != nil {
		t.Fatal(err)
	}
	h, err := windows.CreateFile(p, windows.GENERIC_READ, windows.FILE_SHARE_READ, nil, windows.OPEN_EXISTING, 0, 0)
	if err != nil {
		t.Fatal(err)
	}
	defer windows.CloseHandle(h)
	leafCalled := false
	leaf := func(windows.Handle) ([]byte, error) { leafCalled = true; return nil, ErrPeer }
	if err := verifyInstallerTrust(h, path, [32]byte{1}, leaf); err == nil || leafCalled {
		t.Fatal("unsigned input reached signer extraction")
	}
}
