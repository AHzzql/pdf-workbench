# PRESS · 文档印制车间（新前端）

一次彻底重写，不是对旧前端的改样式。旧应用在 `../frontend`（Vue 3），本项目是独立可运行的 **React 19 + TypeScript + Vite** 应用，目录、状态管理、组件、样式与交互全部新写，只复用后端接口契约与 `pdfjs-dist`。

```text
npm install
npm run dev          # http://127.0.0.1:5174，/api 代理到 127.0.0.1:8080
npm run build        # 产物在 dist/
npm run typecheck
npm test             # Playwright，4 条用例（接口用本地 mock）
npm run visual-check # 截图 + 横向溢出检查，输出到 .screenshots/
```

## 设计母题：印刷车间

界面被当作一间印刷车间来布置，而不是仪表盘：

| 界面 | 车间对应物 |
|---|---|
| 左侧竖排 01–07 | 印版架（每块版是一类作业） |
| 中间冷灰方格区 | 台面 / 拼版台，PDF 是唯一亮面 |
| 下方白样纸 | 校样（结果），四角是对位裁切标记 |
| 右侧米色面板 | 纸质工单，左缘有撕纸齿孔 |
| 黑底红影按钮 | 印刷机的启动键 |
| 顶部 4px 红条 | 纸边印色 / 裁切余量 |

- 色板：纸 `#f3eee3`、墨 `#17140f`、一版蓝 `#1b3fe0`、一版朱 `#ff4a1f`，只用四色。
- 字体：Fraunces（标题，可变衬线）、Archivo（界面，可变无衬线）、Space Mono（编号、参数、数值），随包自托管。
- 细节：硬投影（凸版错位）、网点底纹、套准圆标、印章式状态、0–2px 圆角与 1.5–2px 墨线。
- 动效：纸张落台、命令台弹入、按钮按下位移，均遵守 `prefers-reduced-motion`。

刻意避开的通用做法：大圆角卡片、深色玻璃拟态、蓝紫渐变、均匀分布的浅色面板。

## 信息架构

```
报头：PRESS · JOB 01 文本提取 · 文档 · 命令(⌘K) · 账户 · 工单
┌ 印版架 ┬──────────── 台面 A ────────────┬ 工单 C ──┐
│ 01–07  │ 页导航 / 缩放 / 换纸 · 纸面 · 缩略图 │ 参数表单 │
│        ├────────── 分隔（可拖拽）────────┤ 运行按钮 │
│        │ 校样 B（结果 / 交付凭条）        │          │
└────────┴──────────────────────────────────┴──────────┘
```

- 台面与校样上下分栏，可拖拽或用方向键调整比例（26%–78%）。
- ≤980px：工单变成右侧抽屉，用报头的「工单」按钮开合。
- ≤760px：印版架转为底部横向版架，报头收敛为图标，内容单列。

## 代码结构

```
src/
  types.ts                 与后端对齐的数据契约
  jobs.ts                  7 类作业的字段 schema、可见性规则、接口映射
  state.ts                 状态形状与默认值
  store.ts                 useSyncExternalStore 外部 store + actions
  lib/api.ts               PDF / 账户 / AI 三组客户端（含 CSRF 与聊天空间）
  lib/pdf.ts               pdfjs 文档加载与页面绘制
  components/
    Shell.tsx              报头 + 印版架
    Stage.tsx              台面、单页画布、缩略图、拖放上纸
    Ticket.tsx             工单容器
    Fields.tsx             schema → 表单控件（含密码、文件、分组、说明）
    Proof.tsx              校样：文本/检索/表格/交付/签名/信息六种呈现
    CommandBar.tsx         ⌘K 命令台
    AccountSheet.tsx       登录、注册、资料、改密
    Note.tsx               AI 便签（SSE 流式快照、引用定位）
  styles/{tokens,base,app}.css
```

与旧前端的关键差别：

1. **schema 驱动**：作业字段与接口映射写在 `jobs.ts`，新增作业只改一处，不再是一个 700 行模板 + 手写分支。
2. **外部 store**：状态在 React 之外，组件用 `useSyncExternalStore` 订阅；无 Context 嵌套、无第三方状态库。
3. **单页台面**：一次只渲染当前页 + 缩略图，取代连续滚动渲染全部页面。
4. **结果即校样**：结果面板按作业类型切换呈现，文本块、检索命中、批注都可点选定位并在纸面高亮。
5. **零 UI 框架**：样式全部手写令牌化 CSS，构建后 CSS 38.7 kB / gzip 8.2 kB。

## 接口

沿用既有后端，无新增接口：

| 用途 | 接口 |
|---|---|
| 七类文档处理 | `POST /api/v1/pdf/{text,tables,images,encrypt,signatures/*,watermark,info}` |
| CSV 导出 | `POST /api/v1/pdf/tables/csv` |
| 账户 | `/api/v1/account/{session,csrf,login,register,profile,password,logout}` |
| AI 阅读 | `/api/v1/pdf/ai/{status,documents,conversations}` + `/ai/runs/{id}/events`（SSE） |

## 验证

| 项目 | 结果 |
|---|---|
| `npm run typecheck` | 通过 |
| `npm run build` | 通过，CSS 38.7 kB、JS 274 kB（pdfjs 单独分包） |
| `npm test` | 4 条 Playwright 用例通过（上纸渲染、运行文本作业与定位高亮、命令台切换、窄屏无溢出） |
| `npm run visual-check` | 8 个宽度无横向溢出、无页面错误；截图覆盖台面、多页缩略图、校样、命令台、账户、便签、交付凭条 |

未覆盖：真实后端链路（账户登录、PDF 处理、AI 生成）依赖 Docker 中间件，本轮未启动；页面内的接口请求用 Playwright 路由 mock 验证。

## 与旧应用切换

新应用默认独立运行在 5174 端口，旧应用与既有部署（Dockerfile、nginx、compose）保持不动。要让新应用成为默认前端，把构建上下文指向 `frontend-v2/` 即可：`Dockerfile` 的前端阶段复制 `frontend-v2`、`nginx.conf` 的静态根目录指向其 `dist`，`compose.yml` 无需改动。