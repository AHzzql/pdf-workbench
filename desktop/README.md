# Paperwork Windows 桌面端

运行 `Paperwork-Windows-x64-2.0.0-Setup.exe` 安装，或将同版本便携 ZIP 完整解压到一个单独目录，再双击 `Paperwork.exe`。安装版与便携版均打包独立桌面窗口、Chromium 运行时和工作台资源，不依赖 Edge、Chrome 或 WebView2。不要只复制单个 EXE。

桌面端连接 `127.0.0.1:5182` 上的新版服务，复用现有 PDF/Word 处理、账户、文件库和 AI。有连接问题时，在桌面端提示重试或退出；不会切换到原版服务或外部浏览器。安装包不包含业务后台、容器或服务凭据。

首次进入为游客。桌面端的本地设置和会话保存在当前 Windows 用户的 Paperwork 应用目录，不与旧版桌面壳或浏览器共享。登录新版的同一账户后，复用该账户的文件库与 AI 对话；游客空间不自动合并。便携版使用相同的应用数据目录。

## 构建

在项目根目录执行：

```powershell
npm --prefix frontend ci
npm --prefix desktop ci
pwsh -File desktop/build-windows.ps1
```

生成目录为 `output/desktop/<版本>/`，包含 Windows x64 安装包、完整便携 ZIP 及 SHA-256 校验文件。桌面资源来自当次构建的 `frontend/dist`；服务地址和路由不改变 Web 版部署。
