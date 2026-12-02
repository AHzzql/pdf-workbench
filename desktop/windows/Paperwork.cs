using System;
using System.Diagnostics;
using System.Drawing;
using System.IO;
using System.Reflection;
using System.Threading.Tasks;
using System.Windows.Forms;
using Microsoft.Web.WebView2.Core;
using Microsoft.Web.WebView2.WinForms;

[assembly: AssemblyTitle("Paperwork Desktop")]
[assembly: AssemblyProduct("Paperwork")]
[assembly: AssemblyVersion("1.1.0.0")]

internal sealed class PaperworkWindow : Form
{
    private static readonly Uri Workbench = new Uri("http://127.0.0.1:5182/#/text");
    private readonly WebView2 view = new WebView2 { Dock = DockStyle.Fill };
    private readonly TableLayoutPanel cover = new TableLayoutPanel { Dock = DockStyle.Fill, BackColor = Color.White };
    private readonly Label message = new Label { AutoSize = true, MaximumSize = new Size(540, 0), Margin = new Padding(0, 0, 0, 14) };
    private readonly Button retry = new Button { Text = "重试连接", AutoSize = true, Visible = false };
    private bool starting;

    internal PaperworkWindow()
    {
        Text = "Paperwork · PDF 工作台";
        StartPosition = FormStartPosition.CenterScreen;
        MinimumSize = new Size(760, 520);
        ClientSize = new Size(1280, 820);
        AutoScaleMode = AutoScaleMode.Dpi;

        var block = new FlowLayoutPanel {
            Anchor = AnchorStyles.None, AutoSize = true, FlowDirection = FlowDirection.TopDown,
            WrapContents = false, Padding = new Padding(20)
        };
        cover.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100));
        cover.RowStyles.Add(new RowStyle(SizeType.Percent, 100));
        cover.Controls.Add(block, 0, 0);
        block.Controls.Add(message);
        block.Controls.Add(retry);
        Controls.Add(view);
        Controls.Add(cover);
        cover.BringToFront();
        Shown += async (sender, e) => await OpenWorkbench();
        retry.Click += async (sender, e) => await OpenWorkbench();
    }

    private async Task OpenWorkbench()
    {
        if (starting) return;
        starting = true;
        ShowCover("正在连接 Paperwork 新版工作台…", false);
        try
        {
            if (view.CoreWebView2 == null)
            {
                var profile = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
                    "Paperwork", "Desktop", "WebView2");
                var environment = await CoreWebView2Environment.CreateAsync(null, profile);
                await view.EnsureCoreWebView2Async(environment);
                view.CoreWebView2.Settings.IsWebMessageEnabled = false;
                view.CoreWebView2.Settings.AreHostObjectsAllowed = false;
                view.CoreWebView2.NavigationStarting += (sender, e) => { e.Cancel = !SameOrigin(e.Uri); };
                view.CoreWebView2.NavigationCompleted += (sender, e) => {
                    if (e.IsSuccess && (e.HttpStatusCode == 0 || e.HttpStatusCode < 400))
                    {
                        cover.Visible = false;
                        view.Focus();
                    }
                    else ShowCover("无法连接新版工作台（127.0.0.1:5182）。请先启动新版服务，再重试。", true);
                };
                view.CoreWebView2.NewWindowRequested += OpenLink;
            }
            view.CoreWebView2.Navigate(Workbench.AbsoluteUri);
        }
        catch (WebView2RuntimeNotFoundException)
        {
            ShowCover("此电脑未安装 Microsoft Edge WebView2 Runtime。安装后可重试。", true);
        }
        catch (Exception exception)
        {
            ShowCover("无法打开桌面工作台（" + exception.GetType().Name + "）。", true);
        }
        finally { starting = false; }
    }

    private void ShowCover(string text, bool retryAvailable)
    {
        message.Text = text;
        retry.Visible = retryAvailable;
        cover.Visible = true;
        cover.BringToFront();
    }

    private static bool SameOrigin(string value)
    {
        Uri target;
        return Uri.TryCreate(value, UriKind.Absolute, out target)
            && target.Scheme == Workbench.Scheme && target.Host == Workbench.Host && target.Port == Workbench.Port
            && target.UserInfo.Length == 0;
    }

    private static void OpenLink(object sender, CoreWebView2NewWindowRequestedEventArgs e)
    {
        e.Handled = true;
        if (e.IsUserInitiated && SameOrigin(e.Uri))
            Process.Start(new ProcessStartInfo(e.Uri) { UseShellExecute = true });
    }

    [STAThread]
    private static void Main()
    {
        Application.EnableVisualStyles();
        Application.SetCompatibleTextRenderingDefault(false);
        Application.Run(new PaperworkWindow());
    }
}
