# Windows native shell candidate (x64)

The WinForms executable opens the local EmberRoute UI in Microsoft Edge
WebView2, not a browser tab. It runs without administrator rights and rejects
elevated startup. It does not install a driver or request UAC. The privileged
tunnel broker is not part of this shell; do not distribute it as a working
system-wide tunnel or describe its normal-user startup as a VPN.

On Windows, with .NET 8 Desktop Runtime, Microsoft Edge WebView2 Runtime, and the
repository's Go toolchain:

    dotnet publish desktop/windows/EmberRoute.Windows.csproj -c Release -r win-x64 --self-contained false -o dist/windows
    cd desktop
    go build -trimpath -o ../dist/windows/emberroute-backend.exe .

Supply the pinned official sing-box ZIP described in the desktop README as
`dist/windows/sing-box-1.14.9-windows-amd64.zip` and launch `EmberRoute.exe`.
Keep the executables and archive together in a user-owned trusted directory.
The Go program checks the archive's embedded SHA-256 before extraction.
The Windows QA workflow builds the components and exercises the native window,
Home, Configs, the import dialog, Settings and backend shutdown as a standard
user. It does not test privileged traffic routing. A passing run retains the
interface-only package under Actions; it is not a public release.

The shell receives a fresh URL from its own child via stdout; it does not put
the token in the command line. The WebView allows only the exact loopback
endpoint, only for the UI's listed routes, and holds no scripting host objects.
It blocks file/remote navigation, extra windows, device permissions and
cross-origin resource requests. Closing the shell closes the child's stdin
pipe, ending its local session. Normal standalone browser preview on other
systems is unchanged.
