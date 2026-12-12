# Windows broker protocol prototype

This is an offline protocol test target, not a runnable service or a shipping
elevation path. It has no listener, no Windows process launcher, and is not
connected to either UI. Never expose it over HTTP, TCP, or a public pipe.

Wire format: four-byte unsigned big-endian length (1–65536), then exact JSON.
Requests: `{"op":"start","profile":"..."}`, `{"op":"state"}`, `{"op":"stop"}`.
Replies contain a fixed state and optional fixed error code. Keep the authenticated
pipe alive with a state request within 30 seconds; broken or malformed streams
stop the session. There are no restart, file, command or settings operations.

Before integration: protect and sign both binaries in a non-user-writable
installation path. Keep WebView2 unprivileged; native controls initiate explicit
Connect and UAC. Pass only non-secret launch metadata using an absolute, verified
helper path. Reject remote pipe clients; require first-instance and restrictive
SID/System ACLs; validate both native PIDs, retained process handles (no PID-only
trust), Windows user SID/session, and trusted executable identity on the actual
pipe endpoints before exposing framing. Validate profile again in the privileged
backend and preclude command routing from web content. Review the up-to-30-second
keepalive/route-close behavior in a dedicated Windows VM. Never use an elevated
HTTP fallback for the native shell.

No OS peer attestation, UAC provisioning, real tunnel, or installer integration
is provided by this package. The release gate remains closed.

Windows preflight helpers now exist, but there is still no RPC listener or
install trust implementation. The OS pipe factory uses the local-only pipe
namespace, a random-entry shape, protected owner/System ACL, and first-instance
and reject-remote flags. Endpoint checks compare the actual pipe PID with a
live retained process handle, match Windows token user and nonzero session, and
require an installer-owned image verifier. Unconfigured verification is refused.
Cross-compiled tests create one temporary unconnected handle (no privileges or
route writes) to check namespace exclusivity.

The disconnected installer preflight validates a fixed local install filename
inside the EmberRoute directory under the OS-known Program Files folder. The
file and directories are opened by handle without following terminal reparse
points; the final normalized DOS path is checked exactly and handles remain
open with no write/delete sharing during verification. The protected owner and
DACL policy rejects user/unknown mutation grants. Native WinVerifyTrust checks
the locked file, with no UI and cache-only chain revocation. The SHA-256 pin
matches the full public DER leaf certificate from that same trust state.

There is no production pin, trusted OS-known-folder provisioning, or approved
leaf-certificate extractor wired here. In particular, do not use "first
certificate found in PE" as the leaf: use the verified state and exact primary
signer. Establish launch-time file identity: retain the same verified file
against modification/replacement across launch and IPC, not merely a filename
reported later by QueryFullProcessImageName. Test signed installed binaries,
same-SID substitutes, parent junctions and tampering on Windows before wiring
privileged IPC. No test installs roots or alters a real Program Files tree.
