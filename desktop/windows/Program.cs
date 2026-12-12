using System.Diagnostics;
using System.Security.Principal;
using System.Text;
using System.Text.RegularExpressions;
using Microsoft.Web.WebView2.Core;
using Microsoft.Web.WebView2.WinForms;

internal static class Program
{
    [STAThread]
    static void Main()
    {
        ApplicationConfiguration.Initialize();
        using var identity = WindowsIdentity.GetCurrent();
        if (new WindowsPrincipal(identity).IsInRole(WindowsBuiltInRole.Administrator))
        {
            MessageBox.Show("Open EmberRoute without administrator rights. This window does not request elevation.",
                "EmberRoute", MessageBoxButtons.OK, MessageBoxIcon.Warning);
            return;
        }
        Application.Run(new EmberWindow());
    }
}

internal sealed class EmberWindow : Form
{
    private static readonly Regex PrivateUrl = new(
        @"\AOpen in your browser: http://127\.0\.0\.1:[1-9][0-9]{0,4}/#[a-f0-9]{64}\z",
        RegexOptions.CultureInvariant | RegexOptions.NonBacktracking);
    private static readonly HashSet<string> PostPaths = new(StringComparer.Ordinal)
        { "/import", "/qr", "/state", "/start", "/stop" };
    private static readonly HashSet<string> AssetPaths = new(StringComparer.Ordinal)
        { "/", "/app.js", "/app.css" };
    private readonly CancellationTokenSource life = new();
    private readonly WebView2 view = new() { Dock = DockStyle.Fill };
    private readonly Label launchStatus = new()
    {
        Dock = DockStyle.Fill, TextAlign = ContentAlignment.MiddleCenter,
        Text = "Preparing EmberRoute…", ForeColor = Color.White,
        BackColor = Color.FromArgb(10, 10, 10), UseMnemonic = false
    };
    private string startupStage = "backend";
    private readonly string sessionDir = Path.Combine(
        Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
        "EmberRoute", "WebViewSessions", Guid.NewGuid().ToString("N"));
    private Process? backend;
    private Uri? origin;
    private bool closing, closed;
    private string? landing;

    public EmberWindow()
    {
        Text = "EmberRoute";
        BackColor = Color.FromArgb(10, 10, 10);
        MinimumSize = new Size(380, 480);
        ClientSize = new Size(600, 745);
        StartPosition = FormStartPosition.CenterScreen;
        Controls.Add(view);
        Controls.Add(launchStatus);
        launchStatus.BringToFront();
        Shown += async (_, _) => await LoadAsync();
        FormClosing += async (_, e) =>
        {
            if (closed) return;
            e.Cancel = true;
            if (closing) return;
            closing = true;
            life.Cancel();
            view.Dispose();
            if (backend is { } child)
            {
                try
                {
                    child.StandardInput.Close();
                    using var timeout = new CancellationTokenSource(TimeSpan.FromSeconds(8));
                    await child.WaitForExitAsync(timeout.Token);
                }
                catch (Exception ex) when (ex is IOException or InvalidOperationException or OperationCanceledException)
                {
                    // EOF is authoritative even when the child is slow to finish cleanup.
                }
                child.Dispose();
            }
            life.Dispose();
            try { Directory.Delete(sessionDir, recursive: true); }
            catch (Exception ex) when (ex is IOException or UnauthorizedAccessException) { }
            closed = true;
            Close();
        };
    }

    private async Task LoadAsync()
    {
        try
        {
            startupStage = "package";
            string root = AppContext.BaseDirectory;
            string agent = Path.Combine(root, "emberroute-backend.exe");
            if (!File.Exists(agent))
            {
                throw new InvalidOperationException("The bundled backend is missing.");
            }
            var options = new ProcessStartInfo
            {
                FileName = agent,
                WorkingDirectory = root,
                UseShellExecute = false,
                RedirectStandardOutput = true,
                RedirectStandardError = true,
                RedirectStandardInput = true,
                CreateNoWindow = true
            };
            options.ArgumentList.Add("-native-shell");
            startupStage = "backend-launch";
            backend = Process.Start(options) ?? throw new InvalidOperationException("The backend did not start.");
            using var timeout = CancellationTokenSource.CreateLinkedTokenSource(life.Token);
            timeout.CancelAfter(TimeSpan.FromSeconds(18));
            startupStage = "backend-handshake";
            var output = backend.StandardOutput;
            var firstLine = new StringBuilder(160);
            var one = new char[1];
            while (firstLine.Length < 160)
            {
                int count = await output.ReadAsync(one.AsMemory(), timeout.Token);
                if (count != 1 || one[0] == '\n') break;
                firstLine.Append(one[0]);
            }
            string line = firstLine.ToString().TrimEnd('\r');
            if (line.Length == 0)
            {
                if (backend.HasExited)
                {
                    startupStage = "backend-exit-" + backend.ExitCode;
                    string errorCode = (await backend.StandardError.ReadLineAsync(timeout.Token) ?? "").Trim();
                    if (errorCode is "EMBER_BOOT_LISTEN")
                        startupStage += "-" + errorCode;
                }
                else startupStage = "backend-empty-handshake";
                throw new InvalidOperationException("The backend did not start a local session.");
            }
            if (!PrivateUrl.IsMatch(line) ||
                !Uri.TryCreate(line["Open in your browser: ".Length..], UriKind.Absolute, out var url))
            {
                throw new InvalidOperationException("The backend did not provide a valid local session.");
            }
            landing = url.AbsoluteUri;
            origin = new Uri(url.GetLeftPart(UriPartial.Authority));
            if (closing) return;
            startupStage = "runtime";
            var env = await CoreWebView2Environment.CreateAsync(userDataFolder: Path.Combine(sessionDir, "WebView"));
            if (closing) return;
            startupStage = "controller";
            var controllerOptions = env.CreateCoreWebView2ControllerOptions();
            controllerOptions.IsInPrivateModeEnabled = true;
            await view.EnsureCoreWebView2Async(env, controllerOptions);
            if (closing) return;
            startupStage = "policy";
            Configure(view.CoreWebView2);
            startupStage = "navigation";
            view.CoreWebView2.NavigationCompleted += (_, e) =>
            {
                if (e.IsSuccess) launchStatus.Hide();
                else LaunchFailed($"navigation-{e.WebErrorStatus}");
            };
            view.CoreWebView2.Navigate(landing);
        }
        catch (Exception) when (closing) { }
        catch (Exception ex) when (ex is InvalidOperationException or IOException or
            OperationCanceledException or System.ComponentModel.Win32Exception or
            WebView2RuntimeNotFoundException or System.Runtime.InteropServices.COMException)
        {
            LaunchFailed(startupStage + "-" + ex.GetType().Name);
        }
    }

    private void LaunchFailed(string stage)
    {
        if (closing) return;
        // A stage and exception type help troubleshoot without showing the
        // private loopback address, bearer token, profile or user paths.
        string display = "EmberRoute startup failed (" + stage + "). Check that the full package and Microsoft Edge WebView2 Runtime are installed.";
        launchStatus.Text = display;
        launchStatus.AccessibleName = display;
        launchStatus.Show();
        launchStatus.BringToFront();
        backend?.StandardInput.Close();
    }

    private bool IsLocal(string value, out Uri? uri) =>
        Uri.TryCreate(value, UriKind.Absolute, out uri) && origin != null &&
        uri.Scheme == "http" && uri.Host == "127.0.0.1" &&
        uri.Port == origin.Port && uri.UserInfo.Length == 0 && uri.Query.Length == 0;

    private void Configure(CoreWebView2 core)
    {
        // No extension, OS, clipboard or arbitrary native bridge is handed to JS.
        core.Settings.AreDevToolsEnabled = false;
        core.Settings.AreDefaultContextMenusEnabled = false;
        core.Settings.AreBrowserAcceleratorKeysEnabled = false;
        core.Settings.AreHostObjectsAllowed = false;
        core.Settings.IsWebMessageEnabled = false;
        core.Settings.IsStatusBarEnabled = false;
        core.Settings.IsGeneralAutofillEnabled = false;
        core.Settings.IsPasswordAutosaveEnabled = false;
        core.NavigationStarting += (_, e) => { if (e.Uri != landing) e.Cancel = true; };
        core.FrameNavigationStarting += (_, e) => e.Cancel = true;
        core.NewWindowRequested += (_, e) => e.Handled = true;
        core.PermissionRequested += (_, e) =>
        {
            e.SavesInProfile = false;
            e.State = CoreWebView2PermissionState.Deny;
        };
        core.LaunchingExternalUriScheme += (_, e) => e.Cancel = true;
        core.AddWebResourceRequestedFilter("*", CoreWebView2WebResourceContext.All,
            CoreWebView2WebResourceRequestSourceKinds.All);
        core.WebResourceRequested += (_, e) =>
        {
            // The page builds its QR in a data URI and explicit export as a
            // same-document blob; neither uses the network.
            if (e.Request.Uri.StartsWith("data:image/png;base64,", StringComparison.Ordinal) ||
                e.Request.Uri.StartsWith("blob:" + origin!.GetLeftPart(UriPartial.Authority) + "/", StringComparison.Ordinal))
                return;
            if (IsLocal(e.Request.Uri, out var uri) && uri != null &&
                ((e.Request.Method == "GET" && AssetPaths.Contains(uri.AbsolutePath)) ||
                 (e.Request.Method == "POST" && PostPaths.Contains(uri.AbsolutePath))))
                return;
            e.Response = core.Environment.CreateWebResourceResponse(null, 403, "Blocked", "Cache-Control: no-store");
        };
    }
}
