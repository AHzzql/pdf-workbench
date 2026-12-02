const { app, BrowserWindow, dialog, Menu, session } = require('electron');
const { readFile } = require('node:fs/promises');
const path = require('node:path');

const appId = 'cn.edu.pdfworkbench.desktop';
const origin = 'http://127.0.0.1:5182';
const workbench = `${origin}/#/text`;
const renderer = app.isPackaged
  ? path.join(process.resourcesPath, 'renderer')
  : path.join(__dirname, '../frontend/dist');
const types = {
  '.html': 'text/html; charset=utf-8',
  '.js': 'text/javascript; charset=utf-8',
  '.mjs': 'text/javascript; charset=utf-8',
  '.css': 'text/css; charset=utf-8',
  '.svg': 'image/svg+xml',
  '.woff2': 'font/woff2',
  '.wasm': 'application/wasm',
};
const contentPolicy = [
  "default-src 'self'", "script-src 'self' 'wasm-unsafe-eval'", "style-src 'self' 'unsafe-inline'",
  "img-src 'self' data: blob:", "font-src 'self' data: blob:", "worker-src 'self' blob:",
  "object-src 'none'", "base-uri 'none'", "frame-ancestors 'none'",
].join('; ');

let window;

function isApiDocs(pathname) {
  return pathname === '/swagger-ui.html' || pathname.startsWith('/swagger-ui/')
    || pathname === '/v3/api-docs' || pathname.startsWith('/v3/api-docs/');
}

async function routeRequest(ses, request) {
  const url = new URL(request.url);
  if (url.origin !== origin) return new Response(null, { status: 403 });

  if (url.pathname.startsWith('/api/') || isApiDocs(url.pathname)) {
    try {
      // Keep Chromium's session cookies and stream uploads/downloads without another listener.
      return await ses.fetch(request, {
        bypassCustomProtocolHandlers: true, credentials: 'include', redirect: 'manual',
      });
    } catch {
      return Response.json({ message: '本机新版服务暂时不可用（127.0.0.1:5182）' }, { status: 503 });
    }
  }

  if (request.method !== 'GET') return new Response(null, { status: 405 });
  const file = url.pathname === '/' ? 'index.html' : /^\/assets\/[\w.-]+$/.test(url.pathname) && url.pathname.slice(1);
  if (!file) return new Response(null, { status: 404 });
  try {
    const bytes = await readFile(path.join(renderer, file));
    return new Response(bytes, {
      headers: {
        'Content-Type': types[path.extname(file)] ?? 'application/octet-stream',
        'Content-Security-Policy': contentPolicy,
        'X-Content-Type-Options': 'nosniff',
        'Cache-Control': 'no-store',
      },
    });
  } catch (error) {
    if (error.code !== 'ENOENT') throw error;
    return new Response(null, { status: 404 });
  }
}

async function waitForService() {
  for (;;) {
    try {
      const response = await fetch(`${origin}/api/v1/account/session`, {
        redirect: 'error', signal: AbortSignal.timeout(4000),
      });
      const contentType = response.headers.get('content-type');
      if (response.status === 200 && contentType?.startsWith('application/json')) {
        const account = await response.json();
        if (typeof account.workspaceId === 'string') return true;
      }
      await response.body?.cancel();
    } catch {
      // Connection and timeout failures use the same interactive retry path.
    }
    const { response } = await dialog.showMessageBox({
      title: 'Paperwork', type: 'warning', message: '新版服务尚未就绪',
      detail: '请启动本机 127.0.0.1:5182 上的 Paperwork 新版服务后重试。',
      buttons: ['重试', '退出'], defaultId: 0, cancelId: 1, noLink: true,
    });
    if (response !== 0) return false;
  }
}

async function start() {
  app.setAppUserModelId(appId);
  Menu.setApplicationMenu(null);

  const ses = session.defaultSession;
  await ses.setProxy({ mode: 'direct' });
  ses.setPermissionRequestHandler((_contents, _permission, reply) => reply(false));
  ses.protocol.handle('http', request => routeRequest(ses, request));

  if (!await waitForService()) {
    app.quit();
    return;
  }

  window = new BrowserWindow({
    title: 'Paperwork · PDF 工作台', width: 1360, height: 900, minWidth: 760, minHeight: 520,
    show: false, backgroundColor: '#f3f2f0',
    webPreferences: { sandbox: true, contextIsolation: true, nodeIntegration: false },
  });
  window.once('ready-to-show', () => window.show());
  await window.loadURL(workbench);
}

if (!app.requestSingleInstanceLock()) {
  app.quit();
} else {
  app.on('second-instance', () => {
    if (!window || window.isDestroyed()) return;
    if (window.isMinimized()) window.restore();
    window.focus();
  });
  app.on('window-all-closed', () => app.quit());
  app.on('web-contents-created', (_event, contents) => {
    contents.on('will-navigate', event => {
      const url = new URL(event.url);
      if (url.origin !== origin || (url.pathname !== '/' && !isApiDocs(url.pathname))) {
        event.preventDefault();
      }
    });
    contents.setWindowOpenHandler(({ url: target }) => {
      const url = new URL(target);
      return { action: url.origin === origin && isApiDocs(url.pathname) ? 'allow' : 'deny' };
    });
  });
  app.whenReady().then(start).catch(error => {
    dialog.showErrorBox('Paperwork 启动失败', error.message);
    app.exit(1);
  });
}
