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
