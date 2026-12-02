# Paperwork Windows 桌面端

解压 `Paperwork-Windows-x64.zip`，双击 `Paperwork.exe`。支持 Windows 10/11 x64，使用系统的 [Microsoft Edge WebView2 Runtime](https://developer.microsoft.com/microsoft-edge/webview2/)。同目录的运行库应与程序一同保留。

桌面程序默认打开 `http://127.0.0.1:5182` 上已启动的 Paperwork 新版。页面、PDF/Word 转换、账号和 AI 使用该服务的同一套功能。桌面端单独保存浏览器会话；同一账号登录后可访问服务端保存的文件与对话。游客会话、点击音效偏好不与普通浏览器共用。

便携包不包含或启动容器、数据库、Writer 或模型服务，也不包含运行凭据。本地部署路径、服务启动和隔离方式见项目部署说明。没有运行中的新版服务时，桌面程序显示连接提示和重试按钮。

在项目根目录执行 `pwsh -File desktop/build-windows.ps1` 生成便携包和 SHA-256 校验文件。构建使用 Windows 自带的 .NET Framework C# 编译器和固定版本的 Microsoft WebView2 SDK。
