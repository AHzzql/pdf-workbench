using System;
using System.ComponentModel;
using System.Diagnostics;
using System.IO;
using System.Net;
using System.Net.Http;
using System.Reflection;
using System.Threading.Tasks;
using System.Windows.Forms;

[assembly: AssemblyTitle("Paperwork Desktop")]
[assembly: AssemblyProduct("Paperwork")]
[assembly: AssemblyVersion("1.1.1.0")]
[assembly: AssemblyFileVersion("1.1.1.0")]

internal static class PaperworkLauncher
{
    private const string Title = "Paperwork · PDF 工作台";
    private static readonly Uri Workbench = new Uri("http://127.0.0.1:5182/#/text");
    private static readonly Uri SessionEndpoint = new Uri(Workbench, "/api/v1/account/session");

    [STAThread]
    private static int Main()
    {
        string error;
        while (!CheckService(out error))
        {
            if (MessageBox.Show(error, Title, MessageBoxButtons.RetryCancel, MessageBoxIcon.Warning)
                != DialogResult.Retry) return 1;
        }

        var data = Path.Combine(AppDomain.CurrentDomain.BaseDirectory, "Paperwork-Data");
        try { Directory.CreateDirectory(data); }
        catch (UnauthorizedAccessException)
        {
            MessageBox.Show("请将 Paperwork.exe 放在可写目录（例如桌面）后再打开。", Title,
                MessageBoxButtons.OK, MessageBoxIcon.Warning);
            return 2;
        }

        if (OpenAppWindow(data)) return 0;

        if (MessageBox.Show("新版服务已就绪，但无法打开 Edge 或 Chrome 的应用窗口。是否使用默认浏览器？",
            Title, MessageBoxButtons.YesNo, MessageBoxIcon.Warning) != DialogResult.Yes) return 2;
        try
        {
            Process.Start(new ProcessStartInfo(Workbench.AbsoluteUri) { UseShellExecute = true });
            return 0;
        }
        catch (Win32Exception)
        {
            MessageBox.Show("请在浏览器地址栏打开 http://127.0.0.1:5182。", Title,
                MessageBoxButtons.OK, MessageBoxIcon.Information);
            return 2;
        }
    }

    private static bool CheckService(out string error)
    {
        error = "无法连接本机新版服务（127.0.0.1:5182）。启动服务后，点击重试。";
        try
        {
            using (var client = new HttpClient(new HttpClientHandler {
                AllowAutoRedirect = false, UseProxy = false, UseCookies = false
            }) { Timeout = TimeSpan.FromSeconds(5) })
            using (var response = client.GetAsync(SessionEndpoint).GetAwaiter().GetResult())
            {
                var type = response.Content.Headers.ContentType;
                if (response.StatusCode == HttpStatusCode.OK && type != null
                    && type.MediaType == "application/json") return true;
                error = "新版服务尚未就绪（HTTP " + (int)response.StatusCode
                    + "）。请确认 Paperwork 新版运行在 127.0.0.1:5182。";
            }
        }
        catch (HttpRequestException) { }
        catch (TaskCanceledException) { }
        return false;
    }

    private static bool OpenAppWindow(string data)
    {
        var local = Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData);
        var roots = new[] {
            Environment.GetFolderPath(Environment.SpecialFolder.ProgramFilesX86),
            Environment.GetFolderPath(Environment.SpecialFolder.ProgramFiles),
            local
        };
        var candidates = new[] {
            new { Profile = "EdgeApp", RelativePath = @"Microsoft\Edge\Application\msedge.exe" },
            new { Profile = "ChromeApp", RelativePath = @"Google\Chrome\Application\chrome.exe" }
        };
        foreach (var candidate in candidates)
        foreach (var root in roots)
        {
            if (string.IsNullOrEmpty(root)) continue;
            var executable = Path.Combine(root, candidate.RelativePath);
            if (!File.Exists(executable)) continue;
            var profile = Path.Combine(data, candidate.Profile);
            var arguments = "--app=\"" + Workbench.AbsoluteUri + "\" --user-data-dir=\""
                + profile + "\" --no-first-run --no-default-browser-check";
            try
            {
                using (var process = Process.Start(new ProcessStartInfo(executable, arguments) { UseShellExecute = true }))
                {
                    if (process == null) continue;
                    // An existing browser instance can accept the request and return zero.
                    if (!process.WaitForExit(750) || process.ExitCode == 0) return true;
                }
            }
            catch (Win32Exception) { /* Try the next installed browser. */ }
        }
        return false;
    }
}
