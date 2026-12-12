//go:build windows

package brokerproto

import (
	"errors"
	"path/filepath"
	"regexp"
	"strings"
	"unsafe"

	"golang.org/x/sys/windows"
)

var (
	errInstallerIdentity = errors.New("trusted installer identity not provisioned")
	pipeNamePattern      = regexp.MustCompile(`^\\\\\.\\pipe\\EmberRoute-[0-9a-f]{32}$`)
)

// installIdentity is a construction-time dependency for the protected installer.
// A production caller must validate a signed publisher pin and volume/path
// ownership before supplying this; no implementation or caller is shipped.
type installIdentity interface {
	verifyProcessImage(process windows.Handle, path string) error
}

func openOwnerPipe(name string, owner *windows.SID, identity installIdentity) (windows.Handle, error) {
	if identity == nil {
		return 0, errInstallerIdentity
	}
	if owner == nil || !owner.IsValid() || !pipeNamePattern.MatchString(name) {
		return 0, ErrPeer
	}
	ownerText := owner.String()
	if ownerText == "" {
		return 0, ErrPeer
	}
	// Protected DACL. SYSTEM manages the object. The interactive owner gets
	// bounded read/write/synchronize rights, deliberately not FILE_CREATE_PIPE_INSTANCE.
	sd, err := windows.SecurityDescriptorFromString("D:P(A;;GA;;;SY)(A;;0x12019b;;;" + ownerText + ")")
	if err != nil {
		return 0, ErrPeer
	}
	namep, err := windows.UTF16PtrFromString(name)
	if err != nil {
		return 0, ErrPeer
	}
	sa := windows.SecurityAttributes{Length: uint32(unsafe.Sizeof(windows.SecurityAttributes{})), SecurityDescriptor: sd}
	return windows.CreateNamedPipe(namep,
		windows.PIPE_ACCESS_DUPLEX|windows.FILE_FLAG_FIRST_PIPE_INSTANCE|windows.FILE_FLAG_OVERLAPPED,
		windows.PIPE_TYPE_BYTE|windows.PIPE_READMODE_BYTE|windows.PIPE_WAIT|windows.PIPE_REJECT_REMOTE_CLIENTS,
		1, MaxFrame+4, MaxFrame+4, 1000, &sa)
}

// verifyPipePeer binds the kernel-reported pipe endpoint to an already retained
// exact launch process object, then validates token SID/session and installed
// signed binary identity. The caller retains the process handle through serving.
func verifyPipePeer(pipe, process windows.Handle, localIsServer bool, identity installIdentity) error {
	if identity == nil {
		return errInstallerIdentity
	}
	var reportedPID uint32
	if localIsServer {
		if err := windows.GetNamedPipeClientProcessId(pipe, &reportedPID); err != nil {
			return ErrPeer
		}
	} else {
		if err := windows.GetNamedPipeServerProcessId(pipe, &reportedPID); err != nil {
			return ErrPeer
		}
	}
	if err := verifyLaunchProcess(process, reportedPID, identity); err != nil {
		return err
	}
	// Reject a broken or replaced connection even if process verification succeeded.
	var recheckedPID uint32
	var err error
	if localIsServer {
		err = windows.GetNamedPipeClientProcessId(pipe, &recheckedPID)
	} else {
		err = windows.GetNamedPipeServerProcessId(pipe, &recheckedPID)
	}
	if err != nil || recheckedPID != reportedPID {
		return ErrPeer
	}
	return nil
}

func verifyLaunchProcess(process windows.Handle, reportedPID uint32, identity installIdentity) error {
	if identity == nil {
		return errInstallerIdentity
	}
	if process == 0 || process == windows.InvalidHandle || reportedPID == 0 {
		return ErrPeer
	}
	expectedPID, err := windows.GetProcessId(process)
	if err != nil || reportedPID != expectedPID {
		return ErrPeer
	}
	var token windows.Token
	if err := windows.OpenProcessToken(process, windows.TOKEN_QUERY, &token); err != nil {
		return ErrPeer
	}
	defer token.Close()
	owner, err := windows.GetCurrentProcessToken().GetTokenUser()
	if err != nil {
		return ErrPeer
	}
	user, err := token.GetTokenUser()
	if err != nil || !owner.User.Sid.Equals(user.User.Sid) {
		return ErrPeer
	}
	session, err := tokenSession(token)
	if err != nil || session == 0 {
		return ErrPeer
	}
	localSession, err := tokenSession(windows.GetCurrentProcessToken())
	if err != nil || session != localSession {
		return ErrPeer
	}
	// WAIT_TIMEOUT means the process named by the retained object is still alive.
	if result, err := windows.WaitForSingleObject(process, 0); err != nil || result != uint32(windows.WAIT_TIMEOUT) {
		return ErrPeer
	}
	buf := make([]uint16, 32768)
	size := uint32(len(buf))
	if err := windows.QueryFullProcessImageName(process, 0, &buf[0], &size); err != nil || size == 0 || size >= uint32(len(buf)) {
		return ErrPeer
	}
	path := windows.UTF16ToString(buf[:size])
	if !validLocalImagePath(path) || identity.verifyProcessImage(process, path) != nil {
		return ErrPeer
	}
	if result, err := windows.WaitForSingleObject(process, 0); err != nil || result != uint32(windows.WAIT_TIMEOUT) {
		return ErrPeer
	}
	return nil
}

func tokenSession(token windows.Token) (session uint32, err error) {
	var size uint32
	err = windows.GetTokenInformation(token, windows.TokenSessionId, (*byte)(unsafe.Pointer(&session)), 4, &size)
	if err == nil && size != 4 {
		err = ErrPeer
	}
	return session, err
}

// Initial syntax checks only. The trusted installer must enforce canonical
// handle identity, reparse-point and ACL restrictions and verify signed bytes.
func validLocalImagePath(path string) bool {
	volume := filepath.VolumeName(path)
	return len(volume) == 2 && volume[1] == ':' && filepath.IsAbs(path) &&
		strings.IndexByte(path[2:], ':') == -1 && !strings.Contains(path, `/`) &&
		filepath.Clean(path) == path && strings.EqualFold(filepath.Ext(path), ".exe")
}
