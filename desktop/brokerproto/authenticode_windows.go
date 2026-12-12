//go:build windows

package brokerproto

import (
	"crypto/x509"
	"path/filepath"
	"strings"
	"unsafe"

	"golang.org/x/sys/windows"
)

// All inputs remain disconnected from the privileged runtime. A zero pin or an
// unknown executable role cannot construct trust, and there is no flag override.
type installedRole string

const (
	installedUI     installedRole = "EmberRoute.exe"
	installedHelper installedRole = "EmberRoute.Tunnel.exe"
)

func newInstallerPreflight(role installedRole, pin [32]byte) (installerPreflight, error) {
	if pin == [32]byte{} || (role != installedUI && role != installedHelper) {
		return installerPreflight{}, errInstallerIdentity
	}
	root, err := knownProgramFiles()
	if err != nil {
		return installerPreflight{}, err
	}
	return installerPreflight{
		programFiles: root, expectedPath: filepath.Join(root, "EmberRoute", string(role)),
		publisherPin: pin, approvedLeaf: verifiedPrimaryLeaf,
	}, nil
}

func knownProgramFiles() (string, error) {
	// x/sys calls SHGetKnownFolderPath and frees the system buffer.
	root, err := windows.KnownFolderPath(windows.FOLDERID_ProgramFilesX64, windows.KF_FLAG_DEFAULT)
	if err != nil || !validKnownProgramFiles(root) {
		return "", errInstallerIdentity
	}
	return root, nil
}

func validKnownProgramFiles(root string) bool {
	v := filepath.VolumeName(root)
	return len(v) == 2 && v[1] == ':' && filepath.IsAbs(root) && len(root) > 3 &&
		filepath.Clean(root) == root && !strings.ContainsAny(root[2:], ":/")
}

const maxLeafSize = 64 * 1024

type verifiedCertificateReader interface {
	primaryContext(state windows.Handle) (uintptr, error)
	copyContext(context uintptr) ([]byte, error)
}

func verifiedPrimaryLeaf(state windows.Handle) ([]byte, error) {
	return readPrimaryLeaf(winTrustCertificateReader{}, state)
}
func readPrimaryLeaf(provider verifiedCertificateReader, state windows.Handle) ([]byte, error) {
	if state == 0 || state == windows.InvalidHandle {
		return nil, ErrPeer
	}
	context, err := provider.primaryContext(state)
	if err != nil || context == 0 {
		return nil, ErrPeer
	}
	data, err := provider.copyContext(context)
	if err != nil || len(data) == 0 || len(data) > maxLeafSize {
		return nil, ErrPeer
	}
	if _, err := x509.ParseCertificate(data); err != nil {
		return nil, ErrPeer
	}
	return data, nil
}

type winTrustCertificateReader struct{}

var (
	winTrustDLL         = windows.NewLazySystemDLL("wintrust.dll")
	verifiedData        = winTrustDLL.NewProc("WTHelperProvDataFromStateData")
	verifiedSigner      = winTrustDLL.NewProc("WTHelperGetProvSignerFromChain")
	verifiedCertificate = winTrustDLL.NewProc("WTHelperGetProvCertFromChain")
)

func (winTrustCertificateReader) primaryContext(state windows.Handle) (uintptr, error) {
	if verifiedData.Find() != nil || verifiedSigner.Find() != nil || verifiedCertificate.Find() != nil {
		return 0, ErrPeer
	}
	data, _, _ := verifiedData.Call(uintptr(state))
	if data == 0 {
		return 0, ErrPeer
	}
	signer, _, _ := verifiedSigner.Call(data, 0, 0, 0) // signer 0; never a timestamp countersigner
	if signer == 0 {
		return 0, ErrPeer
	}
	if extra, _, _ := verifiedSigner.Call(data, 1, 0, 0); extra != 0 {
		return 0, ErrPeer
	}
	cert, _, _ := verifiedCertificate.Call(signer, 0) // leaf index
	if cert == 0 {
		return 0, ErrPeer
	}
	// Leading CRYPT_PROVIDER_CERT fields, wintrust.h. Compare the provider's
	// struct size before accepting its certificate pointer. Read only our own
	// process memory and never turn a NativeProc uintptr into a Go pointer.
	var prefix struct {
		Size    uint32
		Context uintptr
	}
	if !readProviderBytes(cert, (*byte)(unsafe.Pointer(&prefix)), unsafe.Sizeof(prefix)) ||
		uintptr(prefix.Size) < unsafe.Sizeof(prefix) || prefix.Context == 0 {
		return 0, ErrPeer
	}
	return prefix.Context, nil
}

func (winTrustCertificateReader) copyContext(context uintptr) ([]byte, error) {
	// Leading CERT_CONTEXT fields, wincrypt.h. Only the raw immutable public
	// bytes are copied; no C pointers survive WinVerifyTrust state closure.
	var cert struct {
		Encoding uint32
		Encoded  uintptr
		Length   uint32
	}
	if !readProviderBytes(context, (*byte)(unsafe.Pointer(&cert)), unsafe.Sizeof(cert)) ||
		cert.Encoding&windows.X509_ASN_ENCODING == 0 || cert.Encoded == 0 ||
		cert.Length == 0 || cert.Length > maxLeafSize {
		return nil, ErrPeer
	}
	der := make([]byte, cert.Length)
	if !readProviderBytes(cert.Encoded, &der[0], uintptr(len(der))) {
		return nil, ErrPeer
	}
	return der, nil
}

func readProviderBytes(at uintptr, to *byte, size uintptr) bool {
	if at == 0 || to == nil || size == 0 {
		return false
	}
	var n uintptr
	err := windows.ReadProcessMemory(windows.CurrentProcess(), at, to, size, &n)
	return err == nil && n == size
}
