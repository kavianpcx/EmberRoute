//go:build windows

package brokerproto

import (
	"crypto/sha256"
	"crypto/subtle"
	"path/filepath"
	"strings"
	"unsafe"

	"golang.org/x/sys/windows"
)

const installerMutationRights = uint32(0x500D0156) // GENERIC_{ALL,WRITE}, DELETE, WRITE_DAC/OWNER, and file mutation rights.

type installerPreflight struct {
	expectedPath string // fixed by trusted installer, never flags, renderer, profile or env
	programFiles string // OS known-folder result, not environment input
	publisherPin [32]byte
	approvedLeaf func(state windows.Handle) ([]byte, error) // leaf DER from the same WinVerifyTrust decision
}

func (i installerPreflight) verifyProcessImage(process windows.Handle, path string) error {
	if i.approvedLeaf == nil || i.publisherPin == [32]byte{} || process == 0 || process == windows.InvalidHandle {
		return errInstallerIdentity
	}
	if !approvedInstallPath(path, i.expectedPath, i.programFiles) {
		return ErrPeer
	}
	// Hold directories and file against rename/write for the duration of
	// verification; the caller separately retains the running process handle.
	var locked []windows.Handle
	defer func() {
		for j := len(locked) - 1; j >= 0; j-- {
			windows.CloseHandle(locked[j])
		}
	}()
	for leaf := path; ; leaf = filepath.Dir(leaf) {
		isDir := !strings.EqualFold(leaf, path)
		handle, err := openProtectedInstallFile(leaf, isDir)
		if err != nil {
			return ErrPeer
		}
		locked = append(locked, handle)
		if strings.EqualFold(leaf, i.programFiles) {
			break
		}
	}
	return verifyInstallerTrust(locked[0], path, i.publisherPin, i.approvedLeaf)
}

func approvedInstallPath(path, expected, programFiles string) bool {
	if !validLocalImagePath(path) || !strings.EqualFold(path, expected) || !filepath.IsAbs(programFiles) || programFiles != filepath.Clean(programFiles) {
		return false
	}
	rel, err := filepath.Rel(programFiles, path)
	if err != nil || rel == "." || rel == ".." || strings.HasPrefix(rel, ".."+string(filepath.Separator)) {
		return false
	}
	// Permit only the app-owned immediate child, not another program or shared folder.
	return strings.EqualFold(filepath.Dir(rel), "EmberRoute")
}

func openProtectedInstallFile(path string, directory bool) (windows.Handle, error) {
	pathW, err := windows.UTF16PtrFromString(path)
	if err != nil {
		return 0, ErrPeer
	}
	handle, err := windows.CreateFile(pathW, windows.GENERIC_READ|windows.READ_CONTROL,
		windows.FILE_SHARE_READ, nil, windows.OPEN_EXISTING,
		windows.FILE_FLAG_OPEN_REPARSE_POINT|windows.FILE_FLAG_BACKUP_SEMANTICS, 0)
	if err != nil {
		return 0, err
	}
	var info windows.ByHandleFileInformation
	if windows.GetFileInformationByHandle(handle, &info) != nil ||
		info.FileAttributes&windows.FILE_ATTRIBUTE_REPARSE_POINT != 0 ||
		(info.FileAttributes&windows.FILE_ATTRIBUTE_DIRECTORY != 0) != directory ||
		!canonicalHandlePath(handle, path) || !hasProtectedInstallerACL(handle) {
		windows.CloseHandle(handle)
		return 0, ErrPeer
	}
	return handle, nil
}

func canonicalHandlePath(handle windows.Handle, expected string) bool {
	buf := make([]uint16, 32768)
	n, err := windows.GetFinalPathNameByHandle(handle, &buf[0], uint32(len(buf)), 0)
	if err != nil || n == 0 || n >= uint32(len(buf)) {
		return false
	}
	return strings.EqualFold(windows.UTF16ToString(buf[:n]), `\\?\`+expected)
}

func hasProtectedInstallerACL(handle windows.Handle) bool {
	sd, err := windows.GetSecurityInfo(handle, windows.SE_FILE_OBJECT, windows.OWNER_SECURITY_INFORMATION|windows.DACL_SECURITY_INFORMATION)
	return err == nil && protectedInstallerACL(sd)
}

func protectedInstallerACL(sd *windows.SECURITY_DESCRIPTOR) bool {
	if sd == nil {
		return false
	}
	owner, _, err := sd.Owner()
	if err != nil || !trustedInstallerSID(owner) {
		return false
	}
	dacl, _, err := sd.DACL()
	if err != nil || dacl == nil {
		return false
	}
	for idx := uint32(0); idx < uint32(dacl.AceCount); idx++ {
		var ace *windows.ACCESS_ALLOWED_ACE
		if windows.GetAce(dacl, idx, &ace) != nil || ace == nil {
			return false
		}
		switch ace.Header.AceType {
		case windows.ACCESS_DENIED_ACE_TYPE:
			continue // conservative: a deny cannot grant mutation rights.
		case windows.ACCESS_ALLOWED_ACE_TYPE:
			if uint32(ace.Mask)&installerMutationRights != 0 && !trustedInstallerSID((*windows.SID)(unsafe.Pointer(&ace.SidStart))) {
				return false
			}
		default:
			return false // callback/object/unknown ACEs require review rather than guesswork.
		}
	}
	return true
}

func trustedInstallerSID(sid *windows.SID) bool {
	if sid == nil || !sid.IsValid() {
		return false
	}
	switch sid.String() {
	case "S-1-5-18", "S-1-5-32-544", "S-1-5-80-956008885-3418522649-1831038044-1853292631-2271478464":
		return true // SYSTEM, BUILTIN Administrators, Windows Modules Installer.
	default:
		return false
	}
}

func verifyInstallerTrust(handle windows.Handle, path string, publishPin [32]byte, leaf func(windows.Handle) ([]byte, error)) error {
	p, err := windows.UTF16PtrFromString(path)
	if err != nil || leaf == nil || publishPin == [32]byte{} {
		return errInstallerIdentity
	}
	const signatureFlags = 3 // WSS_VERIFY_SPECIFIC | WSS_GET_SECONDARY_SIG_COUNT
	settings := windows.WinTrustSignatureSettings{
		Size:  uint32(unsafe.Sizeof(windows.WinTrustSignatureSettings{})),
		Index: 0, Flags: signatureFlags, SecondarySigs: ^uint32(0), VerifiedSigIndex: ^uint32(0),
	}
	fi := windows.WinTrustFileInfo{Size: uint32(unsafe.Sizeof(windows.WinTrustFileInfo{})), FilePath: p, File: handle}
	trust := windows.WinTrustData{
		Size: uint32(unsafe.Sizeof(windows.WinTrustData{})), UIChoice: windows.WTD_UI_NONE,
		RevocationChecks: windows.WTD_REVOKE_WHOLECHAIN, UnionChoice: windows.WTD_CHOICE_FILE,
		StateAction: windows.WTD_STATEACTION_VERIFY, ProvFlags: windows.WTD_REVOCATION_CHECK_CHAIN_EXCLUDE_ROOT | windows.WTD_CACHE_ONLY_URL_RETRIEVAL,
		FileOrCatalogOrBlobOrSgnrOrCert: unsafe.Pointer(&fi), SignatureSettings: &settings,
	}
	err = windows.WinVerifyTrustEx(windows.InvalidHWND, &windows.WINTRUST_ACTION_GENERIC_VERIFY_V2, &trust)
	defer func() {
		trust.StateAction = windows.WTD_STATEACTION_CLOSE
		_ = windows.WinVerifyTrustEx(windows.InvalidHWND, &windows.WINTRUST_ACTION_GENERIC_VERIFY_V2, &trust)
	}()
	if err != nil || trust.StateData == 0 || !onlyPrimarySignature(settings) {
		return ErrPeer
	}
	der, err := leaf(trust.StateData)
	if err != nil || !matchesPublisher(publishPin, der) {
		return ErrPeer
	}
	return nil
}

func matchesPublisher(pin [32]byte, der []byte) bool {
	hash := sha256.Sum256(der)
	return len(der) > 0 && pin != [32]byte{} && subtle.ConstantTimeCompare(pin[:], hash[:]) == 1
}

func onlyPrimarySignature(settings windows.WinTrustSignatureSettings) bool {
	return settings.SecondarySigs == 0 && settings.VerifiedSigIndex == 0
}
