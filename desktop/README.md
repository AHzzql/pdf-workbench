# Paperwork Windows 桌面端

已启动新版服务的本机，可双击构建产物 `Paperwork-Desktop.lnk`，直接在 Edge 应用窗口打开工作台。此快捷方式只适用于生成它的电脑，浏览器配置保存在输出目录的 `Paperwork-Local-Data`。

双击 Windows x64 版 EXE，或解压便携 ZIP 后双击其中的 `Paperwork.exe`。启动器使用已安装的 Microsoft Edge 应用窗口，Edge 无法启动时尝试 Chrome；不依赖旧版内嵌 WebView2 控件，也不需要随 EXE 复制 DLL。

启动器先确认本机 `http://127.0.0.1:5182` 上的新版服务可用，再打开专用工作台窗口。页面、PDF/Word 转换、账号和 AI 复用该服务。服务未就绪时显示地址和重试按钮；浏览器应用窗口无法打开时可手动使用默认浏览器。

将 EXE 放在可写目录。桌面应用窗口的独立配置保存在 EXE 同目录的 `Paperwork-Data`，不读取普通浏览器或旧版 WebView2 会话。默认进入游客模式；登录同一账户后可以恢复该账户的文件库和 AI 对话。便携包不包含后台、容器或运行凭据。

在项目根目录执行 `pwsh -File desktop/build-windows.ps1` 生成带版本号的 EXE、便携 ZIP 和 SHA-256 校验文件。构建使用 Windows 的 .NET Framework C# 编译器。
