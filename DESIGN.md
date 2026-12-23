# MyXterm Server 设计及实现文档

> Web SSH 远程终端后端。目标是把 MobaXterm 一类的桌面远程运维工具 Web 化：浏览器负责界面与终端渲染，后端负责 SSH/SFTP 协议网关、多用户认证与数据持久化。
>
> 项目路径：`D:\Project\personal\Java\my-xterm-server`　｜　配套前端：`D:\Project\personal\Vue\my-xterm-view`
>
> 启动与命令速查见 [README.md](./README.md)，本文聚焦**设计思路与具体实现**。

---

## 1. 技术选型

| 领域 | 选型 | 版本 | 选用理由 |
|---|---|---|---|
| 语言 | Java | 21 | 虚拟线程（`Thread.ofVirtual()`）天然适配「每个 SSH 会话一个阻塞读循环」的长连接模型，单机可支撑大量并发会话 |
| 框架 | Spring Boot | 3.4.6 | 新版 WebSocket/Jakarta 生态，与 Java 21 匹配 |
| ORM | MyBatis-Plus | 3.5.7 | 沿用参考工程 `task-view-server` 的分层风格；3.5.9 把分页拦截器拆到独立模块，故固定 3.5.7 |
| 数据库 | MySQL | 5.7 | 用户本机环境；库 `my_xterm`，`utf8mb4` / `utf8mb4_unicode_ci` |
| 缓存 | Redis | 6.2 | `localhost:6379` 密码 `redis123456`，使用 **DB6** 记录在线会话，其余库保持空闲 |
| SSH/SFTP | SSHJ | 0.39.0 | API 相对简洁；支持密码/私钥认证、交互式 shell、SFTP |
| 认证 | jjwt | 0.12.6 | JWT 签发与校验（新 API：`Jwts.builder()` / `parser().verifyWith()`） |
| 密码哈希 | spring-security-crypto (BCrypt) | 随 Boot 管理 | 只引入 crypto 模块，不引入整套 Spring Security |
| 凭据加密 | JDK AES-GCM | — | 密码/私钥/口令以 AES-256-GCM 加密后入库 |
| 构建 | Maven | 3.6.3（IDEA 自带） | `JAVA_HOME` 需指向 `D:\usr\local\jdk-21.0.6` |

---

## 2. 总体架构

浏览器无法直接发起原始 TCP/SSH 连接，因此后端必须常驻，充当协议网关。整体分为五层：

```mermaid
flowchart TB
    subgraph FE["浏览器 (Vue 3)"]
        UI["登录页 / 会话树 / 多标签终端 / SFTP 面板"]
        XT["xterm.js 终端渲染"]
    end

    subgraph BE["Spring Boot 后端"]
        direction TB
        HTTP["REST 控制器层<br/>/api/auth · /api/hosts · /api/groups · /api/sftp"]
        ITC["AuthInterceptor<br/>JWT 校验 → UserContext"]
        WS["TerminalWebSocketHandler<br/>/ws/terminal"]
        SVC["Service 业务层<br/>用户 / 会话 / 分组 / SFTP"]
        SSH["SSH 网关层<br/>SshSessionManager · TerminalSession · SftpService"]
    end

    DB[("MySQL 5.7<br/>t_user / t_host_group / t_host")]
    RDS[("Redis DB6<br/>在线会话状态")]
    SRV["目标 Linux 服务器<br/>SSH :22 / SFTP"]

    UI -->|"HTTPS REST"| HTTP
    XT <-->|"WebSocket (base64 字节流)"| WS
    HTTP --> ITC --> SVC
    WS -->|"握手校验 token"| SVC
    SVC --> SSH
    SVC --> DB
    SSH --> RDS
    SSH <-->|"SSHJ"| SRV
```

**关键设计决策**

1. **REST 与 WebSocket 分工**：会话/分组/文件管理等「请求-响应」型操作走 REST；终端 I/O 这种持续双向字节流走 WebSocket。
2. **多用户从头设计**：所有业务表带 `user_id`，所有查询强制按当前用户过滤，避免后期补丁式改造。
3. **认证双通道**：HTTP 请求由拦截器统一鉴权；WebSocket 握手阶段单独校验 token（WS 不经过 MVC 拦截器）。
4. **虚拟线程读循环**：SSH shell 的输出读取是阻塞 I/O，用虚拟线程避免占用平台线程。

---

## 3. 数据模型

三张业务表均含 `id`（雪花 ID，`VARCHAR(32)`）、`create_time`、`update_time`、`deleted`（逻辑删除）公共字段（见 `BaseEntity`）；另有一张 UI 状态表 `t_ui_state` 以 `user_id` 为主键（见下文）。

```mermaid
erDiagram
    t_user ||--o{ t_host_group : owns
    t_user ||--o{ t_host : owns
    t_user ||--o| t_ui_state : has
    t_host_group ||--o{ t_host_group : parent_of
    t_host_group ||--o| t_host : groups

    t_user {
        varchar id PK
        varchar username UK "登录账号, (username,deleted) 唯一"
        varchar password "BCrypt 哈希"
        varchar nickname
        tinyint status "1启用 0禁用"
        varchar role "admin/user"
        datetime last_login_time
    }
    t_host_group {
        varchar id PK
        varchar user_id FK "所属用户"
        varchar name "文件夹名"
        varchar parent_id FK "父文件夹, 空=根目录"
        int sort_order
    }
    t_host {
        varchar id PK
        varchar user_id FK "所属用户"
        varchar group_id FK "所属文件夹, 非空"
        varchar name "会话名"
        varchar host
        int port "默认22"
        varchar username "SSH用户名"
        varchar auth_type "password/key"
        varchar password_enc "AES密文"
        text private_key_enc "AES密文"
        varchar passphrase_enc "AES密文"
        varchar encoding "默认UTF-8"
        varchar color
        varchar remark
        int sort_order
    }
    t_ui_state {
        varchar user_id PK "所属用户(每个用户一条)"
        mediumtext state_json "序列化的 UI 状态 JSON"
        bigint saved_at "前端保存时间戳(ms), 多端比较"
        datetime update_time
    }
```

- 建表脚本：`src/main/resources/schema.sql`，由 `spring.sql.init.mode=always` 在启动时执行（`CREATE DATABASE IF NOT EXISTS` + `CREATE TABLE IF NOT EXISTS`，幂等）。旧库通过 `INFORMATION_SCHEMA` 判断后 `ALTER TABLE ADD COLUMN parent_id` 迁移（MySQL 5.7 无 `ADD COLUMN IF NOT EXISTS`）。
- `t_host_group.parent_id` 形成文件夹树；每个用户有固定 id `ungrouped_<userId>` 的真实内置根文件夹，由 `DefaultGroupInitializer` 统一初始化（启动时为已有用户补齐并把历史 `group_id IS NULL` 的会话迁移进去，注册时为新用户立即创建）。命名：老用户沿用「未分组」，新注册用户为「用户会话」；内置根目录可重命名，删除时服务端清空其下**所有会话及子目录**并保留根目录原有名称，不会让树根消失。
- 唯一键 `uk_user_username (username, deleted)` 配合逻辑删除：删除后 `deleted=1` 释放账号名，未被删除的账号名保持唯一。
- 索引：`idx_group_user(user_id)`、`idx_group_parent(parent_id)`、`idx_host_user(user_id)`、`idx_host_group(group_id)` 支撑按用户/文件夹过滤。
- `MyMetaObjectHandler` 自动填充 `createTime` / `updateTime` / `deleted`；MyBatis-Plus 全局配置 `map-underscore-to-camel-case: true`。

---

## 4. 认证与多用户隔离

### 4.1 登录 / 注册

- `POST /api/auth/register`：`RegisterDTO`（用户名 3-32、密码 6-64、昵称选填）→ BCrypt 加密 → 插入 `t_user`。
- `POST /api/auth/login`：按用户名查询 → `BCryptPasswordEncoder.matches` 校验 → 签发 JWT（含 `userId`、`username`，有效期 7 天）→ 返回 `{token, user}`。
- 默认管理员 `admin / admin123` 由 `DataInitializer`（`CommandLineRunner`）在首次启动时检测并创建，密码同样 BCrypt 加密。

### 4.2 JWT 校验链路

```mermaid
sequenceDiagram
    participant C as 客户端
    participant I as AuthInterceptor
    participant U as UserContext
    participant S as Service
    participant DB as MySQL

    C->>I: /api/hosts (Authorization: Bearer <jwt>)
    I->>I: resolveToken → validateToken
    alt token 无效
        I-->>C: HTTP 401 + R.fail
    else token 有效
        I->>I: parseToken 取 userId/username
        I->>U: ThreadLocal.set(userId, username)
        I->>S: 放行
        S->>DB: WHERE user_id = UserContext.getUserId()
        S-->>C: 仅当前用户数据
        I->>U: afterCompletion → clear()
    end
```

- `UserContext` 是基于 `ThreadLocal` 的当前用户上下文，`AuthInterceptor.afterCompletion` 负责清理，防止线程池复用导致串号。
- 放行规则：`/api/auth/**`（登录、注册）与 `OPTIONS` 预检请求。

### 4.3 WebSocket 握手鉴权

WebSocket 连接不经过 MVC 拦截器，因此单独实现 `AuthHandshakeInterceptor`：

- 浏览器 WS 无法自定义 Header，token 通过 query 传递：`ws://host/ws/terminal?token=<JWT>`。
- `beforeHandshake` 校验 token，校验通过后把 `userId`、`username` 写入 `WebSocketSession.attributes`。

### 4.4 隔离落点（重要 Bug 修复）

初版在 WS 链路直接调用 `hostService.getMyHost(hostId)`，该方法内部依赖 `UserContext` ThreadLocal——但 WS 线程没有经过 HTTP 拦截器，`UserContext` 为空，导致有权限的用户也连不上。

修复方式：为 `HostService` 增加显式 userId 重载 `getMyHost(hostId, userId)`，WS 链路（`SshSessionManager.open`）传入握手阶段注入的 `userId`；HTTP 链路继续使用无参重载。**这是多用户隔离的关键实现点**：即使攻击者拿到他人的 `hostId`，也会因 `WHERE user_id = ?` 查不到记录而被拒绝（已实测越权连接被拦截）。

---

## 5. 凭据安全

`AesUtil` 使用 **AES-256-GCM**（`AES/GCM/NoPadding`），密钥来自 `crypto.aes-key`（必须 16/24/32 字节，当前 32 字节）。

- 密文格式：`Base64( 12字节IV || 密文+Tag )`，Tag 长度 128 bit。每次加密随机生成 IV，相同明文得到不同密文。
- 加密对象：SSH 密码 `password_enc`、私钥 `private_key_enc`、私钥口令 `passphrase_enc`。
- 写入：`HostServiceImpl.saveHost` 接收 `HostDTO` 明文 → 加密入库；编辑时 `keepCredential=true` 表示保留原凭据（明文留空则不覆盖）。
- 读取：`HostVO` **不返回任何密文或明文**，仅带 `hasPassword` / `hasPrivateKey` 布尔标记，供前端显示「已配置」。
- 使用：`SshSessionManager.open` 时才解密，解密后仅存在于内存并立即用于建立连接。
- 导出结构：`GET /api/hosts/export?groupId=` 导出该文件夹**及其所有子文件夹**下的会话，根节点含 `type` / `version`(=2) / `groupName` / `includeCredentials` / `note` / `folders`。`folders` 是导出根下所有子文件夹的相对路径（含没有任何会话的空文件夹），每条会话带 `folderPath`（相对导出根的路径，`/` 分隔；根目录会话为 `""`），两者共同用于导入时还原层级。`remark` 与凭据字段的空值统一导出为空串，避免 JSON 中出现 `null`。
- 明文凭据：`session.export.include-credentials` 控制是否把 `password` / `privateKey` / `passphrase` **解密成明文写入 JSON**。默认为 `true`（方便导出后直接再导入，适合本地可信环境），可在 `application.yml` 改为 `false` 只导出会话配置。
- 导入层级：`POST /api/hosts/import` 先按 `folders` 重建文件夹结构（含空文件夹），再按每条会话的 `folderPath` 逐级查找/创建同名子目录并落库会话（最多 20 层，路径段会清洗 `.` / `..` / 分隔符并限长）。`sessions` 允许为空，以支持只导入文件夹结构。`groupId` 为空表示从空白区域导入到树根：路径段挂在用户文件夹树顶层，无路径的会话进入内置「未分组」；`groupId` 非空表示右键某文件夹导入：路径段挂在该文件夹之下。`version: 1` 的旧 JSON 无 `folderPath`/`folders`，全部平铺到目标位置。
- 导入安全：目标根分组强制取自请求顶层 `groupId`，忽略会话自身的 `id` / `groupId`；子目录一律挂在目标根之下，防止越权写入。明文凭据按同样的 AES-GCM 流程重新加密入库。
- 拖拽移动：会话移动 `POST /hosts/{id}/move?groupId=` 只更新 `group_id`，**不触碰凭据**（区别于 `save` 会重设凭据），目标文件夹归属当前用户才允许，否则 404。文件夹移动 `POST /groups/{id}/move?parentId=` 复用 `validateParent` 做归属校验与成环校验（禁止移入自身/子孙，400），并禁止移动内置根目录（400）；`parentId` 为空=移到树根。前端拖拽会先做同样的成环前置拦截，后端校验兜底。

---

## 6. SSH 终端网关（核心）

### 6.1 类职责

| 类 | 职责 |
|---|---|
| `TerminalSession` | 封装单个 SSH 连接的 `SSHClient` / `Session` / `Shell`，提供 `connect` / `write` / `resize` / `startReadLoop` / `close` |
| `SshSessionManager` | 维护 `terminalId → TerminalSession` 的 `ConcurrentHashMap`；负责解密凭据、建连、标记 Redis 在线、清理会话 |
| `TerminalWebSocketHandler` | WS 消息编解码、状态机、线程安全推送 |
| `AuthHandshakeInterceptor` | WS 握手鉴权（见 4.3） |

### 6.2 建立连接（`TerminalSession.connect`）

1. `new SSHClient()`，注册 `PromiscuousVerifier`（接受任意主机密钥——见安全提示）。
2. `connect(host, port)`，`setConnectTimeout(10000)`，`setTimeout(0)`（长连接不因空闲超时断开）。
3. 认证：
   - 密码：`client.authPassword(username, credential)`。
   - 私钥：根据 PEM 内容判断 `OPENSSH PRIVATE KEY` → `OpenSSHKeyFile`，否则 `PKCS8KeyFile`；用 `init(Reader, PasswordFinder)` 从字符串加载（`PasswordUtils.createOneOff`），支持口令。
4. **分配伪终端（关键）**：`((SessionChannel) session).allocatePTY("xterm-256color", 80, 24, 0, 0, emptyMap())`。
   > **踩坑**：不要用 `allocateDefaultPTY()`——SSHJ 0.39 内部硬编码 `TERM=vt100`。`less`/`vim` 依据 TERM 决定是否进入备用屏（smcup/1049h），vt100 下不进备用屏，退出后内容残留在主屏，不像 MobaXterm 那样"退出即清屏"。必须显式用 `allocatePTY` 指定 `xterm-256color`。TERM 放在 pty-req 里指定，不受服务器对 env 请求的拒绝影响。
5. 设置 `LANG`：SSHJ 的 `env` 请求在部分服务器（如 OpenSSH 8.0）会被拒绝，已用 try-catch 包裹，**失败不影响连接**。TERM 不再通过 env 设置（见第 4 步）。
6. `session.startShell()` 启动交互 shell。

### 6.3 读循环与写

- `startReadLoop` 用 `Thread.ofVirtual().name("ssh-reader-", 0).start(...)` 启动虚拟线程，8 KB 缓冲区循环 `in.read(buf)`，每读到一块通过回调 `onData(byte[])` 推送给 WebSocket。
- `write(byte[])` 为 `synchronized`，向 shell 输出流写入并 flush，避免并发写乱序。
- 连接断开（read 返回 -1 或异常）时通过 `onClose` 回调通知前端发送 `closed` 消息。

### 6.4 窗口缩放（resize）

调用 `SessionChannel.changeWindowDimensions(cols, rows, 0, 0)`（SSHJ 0.39 的公共 API，按 SSH `window-change` 协议顺序写入列数/行数/像素宽/像素高）通知服务端 PTY 更新尺寸。

> **重要教训**：早期实现误用反射去调一个并不存在的 `requestWindowChange` 方法，反射异常被 catch 吞掉，导致 resize 从未真正生效——PTY 一直停留在 `allocateDefaultPTY()` 的默认 24×80。后果是 `less`、`vim` 这类全屏程序只按 24 行渲染，占用终端左上角一小块，下方大片空白。修复后经 `stty size` 实测：发送 `cols=100 rows=40` 返回 `40 100`，vim 进入 alternate screen 后绘制到第 40 行，全屏铺满正常。前端在容器尺寸变化（`ResizeObserver` / `window.resize`）时计算行列并发送 `resize` 消息。

### 6.5 会话生命周期与在线状态

- 每个连接分配 `terminalId`（无连字符 UUID）存入 `ConcurrentHashMap`。
- Redis `xterm:online:{userId}` 是 Hash 结构：`field=terminalId, value=hostId`，TTL 24 小时；连接关闭时删除对应 field。Redis 操作失败只告警，不影响连接可用性。
- WS 关闭或传输异常时调用 `sessionManager.close(terminalId, userId)`，释放 shell/session/client 所有资源，避免 SSH 连接泄漏。

### 6.6 WebSocket 协议

端点：`ws://{host}:{port}/ws/terminal?token=<JWT>`

客户端 → 服务端：

```json
{"type":"open","hostId":"..."}
{"type":"input","data":"<base64>"}
{"type":"resize","cols":120,"rows":30}
{"type":"ping"}
```

服务端 → 客户端：

```json
{"type":"opened","terminalId":"..."}
{"type":"data","data":"<base64>"}
{"type":"error","message":"..."}
{"type":"closed"}
{"type":"pong"}
```

- 终端数据是含 UTF-8 中文与控制字符的二进制流，统一用 **Base64** 编解码，避免 JSON 转义与字符编码问题；前端 `xterm.write(Uint8Array)` 还原字节。
- `send()` 用 `synchronized` 保证 WS 线程与虚拟线程读循环并发推送时的线程安全。
- 心跳：前端每 25 秒发 `ping`，服务端回 `pong`。

消息时序：

```mermaid
sequenceDiagram
    participant FE as 前端 xterm
    participant WS as WebSocket
    participant M as SshSessionManager
    participant T as TerminalSession(虚拟线程)
    participant LH as 目标 Linux

    FE->>WS: open(hostId)
    WS->>M: open(hostId, userId)
    M->>M: 查库(按userId) + AES解密凭据
    M->>LH: SSHJ 连接 + 认证 + startShell
    M-->>WS: terminalId
    WS-->>FE: opened
    WS->>T: startReadLoop
    LH-->>T: shell 输出字节
    T-->>WS: data(base64)
    WS-->>FE: xterm.write(bytes)
    FE->>WS: input(base64)
    WS->>T: write(bytes)
    T->>LH: shell 输入
    FE->>WS: resize(cols,rows)
    WS->>T: changeWindowDimensions(cols,rows)
    FE->>WS: WS close
    WS->>M: close(terminalId,userId)
    M->>T: close() 释放资源
```

---

## 7. SFTP 文件管理

采用**短连接**设计：每次文件操作临时建立 SSH + SFTP 连接，操作完成后关闭。相比维护长连接状态更简单可靠，代价是每次操作有连接开销（内网场景可接受）。

- `SftpService` 封装 `list` / `browse` / `home` / `downloadEntry` / `upload` / `uploadFiles` / `mkdir` / `delete` / `deleteMany` / `rename`，统一先 `hostService.getMyHost(hostId)` 校验归属，再解密凭据、连接、操作。
- `RemoteResourceInfo` 提供 `isDirectory()` / `getSize()` / `getMtime()`；文件读写用 `RemoteFile.read/write` 循环配合内存流实现（SSHJ 0.39 的 `SFTPClient.get/put` 不接受 OutputStream/InputStream，需绕开）。
- **目录浏览加速**：`browse(hostId, path)` 在单个 SSH+SFTP 连接里 `canonicalize(path)` 得到绝对路径并复用 `listFiles` 列目录，返回 `BrowseResult(path, files)`。原先前端切 tab 要 `home` + `list` 两次连接，现在一次完成；配合前端缓存实现秒显。
- **目录下载**：`downloadEntry` 先 `stat` 判断类型；目录时递归 `ls` + `lstat`（跳过符号链接防循环），用 `ZipOutputStream` 打成 `目录名.zip` 返回 `DownloadFile(filename, contentType, data)`。最大深度 32 层、单次传输总大小 500 MB 保护。
- **单文件流式下载**：`/api/sftp/stream` 用 `StreamingResponseBody`。`fileSize` 先 `stat` 拿大小并设置 `Content-Length`（超 500 MB 直接拒绝），`streamFile` 在响应输出流上边读 SFTP 边写、逐块 flush。解决原先 `downloadEntry` 把整个文件读进内存后才返回导致大文件进度条长时间停在 0% 的问题；前端 `ReadableStream` 按 `Content-Length` 实时显示进度。
  - **异步线程鉴权**：`StreamingResponseBody` 在异步线程执行，拿不到请求线程的 `UserContext` ThreadLocal。controller 在请求线程先取 `UserContext.getUserId()` 传给 `streamFile(hostId, path, out, userId)`，`connect` 改用 `hostService.getMyHost(hostId, userId)` 显式校验归属（与 WebSocket 同理），否则异步任务会因"会话不存在或无权限"返回 500。
- **文件夹上传**：`uploadFiles(hostId, dir, paths, streams, uploadId)` 接收与 `MultipartFile` 顺序对应的相对路径，先 `sftp.mkdirs` 创建父目录再写文件；`safeRelativePath` 拒绝绝对路径与 `..` 段，防止写到目标目录之外。单文件最大 500 MB（`writeFile` 与 Spring `multipart.max-file-size/max-request-size` 双重限制）。
- **上传真实进度（WebSocket 推送）**：浏览器上传分两段——① 浏览器→后端（`xhr.upload.onprogress` 可测，本机很快），② 后端→远端 SFTP（真正耗时）。`UploadProgressTracker`（Spring `@Component`）按 `uploadId` 维护 `{total, written, done}`，controller 在 `upload-files` 入口 `start`，`writeFile` 每写一块 `advance`（100ms 节流推送），`finally` 里 `finish`。
  - **早期用 HTTP 轮询 `GET /upload-progress` 曾导致进度卡在 40%**：大文件上传时浏览器在同一域名 keep-alive 连接上会复用连接，轮询 GET 请求被上传 POST 长时间占用/排队，前端拿不到 `written`，进度死卡在浏览器→后端这段的上限 40%。实测后端进度上报本身正常（written 平滑增长），确认瓶颈在 HTTP 轮询的连接层面。
  - **改为 WebSocket 主动推送**：新增 `ws://.../ws/upload-progress?token=&uploadId=`（`UploadProgressWebSocketHandler`，复用 `AuthHandshakeInterceptor` 鉴权）。WS 是独立连接，不受上传 POST 阻塞；客户端订阅后 tracker 立即推一次当前快照，之后 `advance`/`finish` 实时推送 `{"type":"progress","total","written","done"}`。断线时前端降级回轮询（兼容旧后端）。进度项在内存，完成后保留 60 秒供迟到订阅者读取，由守护线程定期清理，无持久化。
  - 前端段1 映射 0~40%，WS 推送的段2 映射 40~100%，`combine()` 合并；`done` 或上传请求返回即置 100%。
- **目录删除**：`deleteRecursive` 用 `lstat` 判断类型，符号链接直接 `rm`，目录先递归清空子项再 `rmdir`；深度上限 32 层。`deleteMany(hostId, List<DeleteTarget>)` 在一次 SSH+SFTP 连接内批量删除多项（前端多选删除走此接口，`DeleteTarget(path, directory)`）。
- `mkdir` 使用 `mkdirs`，支持一次创建多级目录。
- `FileController` 暴露：

  | 方法 | 路径 | 说明 |
  |---|---|---|
  | GET | `/api/sftp/browse?hostId=&path=` | 一次连接内 `canonicalize` + `ls`，返回 `{ path, files }`；`path` 为空表示 home。前端 tab 切换走此接口 |
  | GET | `/api/sftp/home?hostId=` | 当前会话用户 home 目录（保留兼容） |
  | GET | `/api/sftp/list?hostId=&path=` | 仅列目录（保留兼容） |
  | GET | `/api/sftp/stream?hostId=&path=` | 单文件流式下载（带 `Content-Length`，进度实时，推荐前端使用） |
  | GET | `/api/sftp/download?hostId=&path=&directory=` | 下载文件/目录（目录为 zip；`Content-Disposition` 用 RFC5987 编码文件名，带 `Content-Length`） |
  | POST | `/api/sftp/upload?hostId=&dir=` | multipart 上传单个文件 |
  | POST | `/api/sftp/upload-files?hostId=&dir=&uploadId=` | multipart 批量上传（form 中 `files` 与 `paths` 顺序对应，`paths` 为相对路径；`uploadId` 可选，用于进度上报） |
  | GET | `/api/sftp/upload-progress?uploadId=` | 查询后端写入远端 SFTP 的进度 `{ total, written, done }` |
  | POST | `/api/sftp/mkdir?hostId=&path=` | 新建目录（支持多级） |
  | POST | `/api/sftp/delete?hostId=&path=&directory=` | 删除文件/目录（目录递归删除，保留兼容） |
  | POST | `/api/sftp/delete-many?hostId=` | 批量删除（body 为 `[{path, directory}]`，一次连接完成） |
  | POST | `/api/sftp/rename?hostId=&from=&to=` | 重命名 |

---

## 8. API 接口总览

除 `/api/auth/**` 外，所有接口需在 Header 携带 `Authorization: Bearer <JWT>`。统一响应包装 `R<T>`：`{ code, msg, data }`，`code=200` 为成功。

| 模块 | 方法 | 路径 | 说明 |
|---|---|---|---|
| 认证 | POST | `/api/auth/register` | 注册 |
| 认证 | POST | `/api/auth/login` | 登录，返回 token + user |
| 认证 | GET | `/api/auth/me` | 当前用户占位接口 |
| 会话 | GET | `/api/hosts` | 列出我的会话（VO，无明文凭据） |
| 会话 | POST | `/api/hosts` | 新建/编辑会话（凭据加密入库） |
| 会话 | DELETE | `/api/hosts/{id}` | 删除会话（逻辑删除） |
| 会话 | POST | `/api/hosts/{id}/move?groupId=` | 拖拽移动会话到文件夹（只改 `group_id`，不动凭据；`groupId` 为空=内置根目录） |
| 会话 | GET | `/api/hosts/export?groupId=` | 导出分组(含子目录)会话 JSON，带 folderPath；是否含凭据明文由配置控制 |
| 会话 | POST | `/api/hosts/import` | 批量导入会话，按 folderPath 重建子目录，返回成功条数 |
| 分组 | GET | `/api/groups` | 列出我的分组 |
| 分组 | POST | `/api/groups` | 新建/编辑文件夹（支持 `parentId`） |
| 分组 | DELETE | `/api/groups/{id}` | 删除普通文件夹及子目录（会话转为未分组）；删除内置根目录则清空其下所有会话和子目录 |
| 分组 | POST | `/api/groups/{id}/move?parentId=` | 拖拽移动文件夹到新父目录（`parentId` 为空=树根）；内置根目录不可移动，禁止移入自身/子孙（成环校验） |
| SFTP | 见第 7 节 | `/api/sftp/**` | 文件管理（含目录 ZIP 下载、文件夹批量上传与递归删除） |
| 终端 | WS | `/ws/terminal?token=` | 见第 6.6 节 |
| 上传进度 | WS | `/ws/upload-progress?token=&uploadId=` | 后端写入远端 SFTP 的真实进度主动推送（替代 HTTP 轮询，解决进度卡 40%）；`GET /api/sftp/upload-progress` 保留作降级兼容 |
| UI 状态 | GET | `/api/ui-state` | 读取当前用户的工作状态备份（tab/视图/SFTP 路径的序列化 JSON + savedAt），无记录返回空 data |
| UI 状态 | POST | `/api/ui-state` | 保存当前用户的工作状态备份，body `{stateJson, savedAt}`，按 JWT userId upsert 到 `t_ui_state` |

全局异常处理 `GlobalExceptionHandler` 把 `BusinessException` 与校验异常统一转为 `R.fail`，避免堆栈泄漏到前端。

### 8.1 UI 工作状态跨端同步

前端把「打开的 tab / 当前激活 tab / 左侧是会话树还是 SFTP / 当前 SFTP 主机与停留路径」序列化为一份 JSON 持久化；后端提供服务端备份以支持换浏览器/换设备恢复：

- **存储**：`t_ui_state` 表以 `user_id` 为主键，每用户一条，`state_json` 存整份 JSON、`saved_at` 存前端时间戳。用 **MySQL 持久化**（不用 Redis），服务重启或缓存清空都不丢。
- **隔离**：`UiStateServiceImpl` 从 `UserContext.getUserId()`（JWT 解析注入）取 userId，前端无需传，天然按用户隔离。
- **接口**：`GET /api/ui-state` 读回 `{stateJson, savedAt}`（无记录返回空 data）；`POST /api/ui-state` 按主键存在即更新、不存在即插入。
- **安全**：tab 只存 `hostId` 不存凭据；恢复时用客户端最新会话列表重建，已删除的会话自动跳过。

---

## 9. 包结构

```
top.yms.xterm
├── MyXtermApplication.java        启动类
├── common/        R.java           统一响应
├── config/        MybatisPlusConfig / WebConfig(CORS+拦截器) / WebSocketConfig
│                  MyMetaObjectHandler(字段填充) / DataInitializer(默认账号)
├── service/       DefaultGroupInitializer(为新用户分配内置根目录：老用户「未分组」/新用户「用户会话」)
│                  SessionExportProperties(会话导出是否含明文凭据)
├── controller/    Auth / Host / Group / File(SFTP)
├── dto/           Login / Register / Host / Group / SessionImport 请求对象
├── vo/            HostVO（脱敏视图）/ HostExportVO / SessionExportVO
├── entity/        BaseEntity / User / HostGroup / Host
├── exception/     BusinessException / GlobalExceptionHandler
├── interceptor/   AuthInterceptor（JWT + UserContext）
├── mapper/        UserMapper / HostMapper / HostGroupMapper
├── service/       UserService / HostService / HostGroupService（impl 子包）
├── ssh/           TerminalSession / SshSessionManager / SftpService
├── util/          JwtUtil / AesUtil / UserContext / GroupUtil(内置未分组id)
└── websocket/     AuthHandshakeInterceptor / TerminalWebSocketHandler / UploadProgressWebSocketHandler
```

---

## 10. 关键实现问题与修复记录

开发过程中解决的几个关键点，供后续维护参考：

1. **端口被环境变量覆盖**：环境注入了 `SERVER__PORT`（值为 51790，随环境变化），Spring Boot 宽松绑定会映射为 `server.port`，覆盖配置文件端口。命令行启动必须显式带 `--server.port=<端口>`（优先级最高）；或在 IDEA Run Configuration 中配置。
   - 各环境端口：`application.yml` 默认 8090；`application-dev.yml` = **8020**（dev）；`application-yyprd.yml` = **9020**（prd）。
   - 前端通过域名访问后端：dev `http://api.myxtermtest.yms.top/api` → nginx → 8020；prd `http://api.myxterm.yms.top/api` → nginx → 9020。hosts 已将两域名映射到 `127.0.0.1`。
   - nginx 对两个域名的 `location /` 均配置 `proxy_http_version 1.1` + `proxy_set_header Upgrade $http_upgrade` + `proxy_set_header Connection $connection_upgrade`（`map $http_upgrade` 生成），保证 WebSocket（`/ws/terminal`、`/ws/upload-progress`）可经域名升级到 101，无需为 WS 单开端口。
2. **MyBatis-Plus 3.5.9 兼容问题**：3.5.9 将 `PaginationInnerInterceptor` 拆分到 `mybatis-plus-jsqlparser` 模块，boot3 starter 未默认携带。降级到 **3.5.7**，分页拦截器仍在 `extension` 包，结构稳定。
3. **SSHJ 0.39 API 差异**：`loadKeys` 只接受文件路径，不支持 PEM 字符串——改用 `OpenSSHKeyFile` / `PKCS8KeyFile` 的 `init(Reader, PasswordFinder)`；`SFTPClient.get/put` 不接受流——改用 `RemoteFile.read/write` 循环；resize 用公共方法 `SessionChannel.changeWindowDimensions(cols, rows, 0, 0)`（早期误用反射调不存在的 `requestWindowChange`，异常被吞导致全屏程序布局错误，见 6.4）。
4. **WS 链路 UserContext 为空**：WS 不经过 MVC 拦截器，导致用户隔离校验失败。增加 `getMyHost(hostId, userId)` 重载，WS 显式传 userId（见 4.4）。
5. **部分 SSH 服务器拒绝 env 请求**：`setEnvVar("LANG")` 抛 `chanreq for env ... failed`，包裹 try-catch 容错；TERM 改由 `allocatePTY` 在 pty-req 阶段指定，避开 env 限制。
6. **`allocateDefaultPTY()` 用 vt100**：导致 less/vim 不进备用屏、退出不清屏（详见 6.2 第 4 步）。改用 `allocatePTY("xterm-256color", ...)` 解决。实测 `$TERM=xterm-256color`，less 进入 1049h、退出 1049l，退出即清屏。
6. **Maven `.part.lock` 残留**：依赖下载中断会留下锁文件导致访问被拒，清理 `~/.m2/repository` 下的 `*.part.lock` / `*.part` 后恢复。
7. **日志只写文件、不打印控制台**：
   - 根因：`application.yml` 里 MyBatis 配了 `log-impl: org.apache.ibatis.logging.stdout.StdOutImpl`，它绕过 logback 直接 `System.out.println` 每条 SQL 和 Row，所以控制台（IDEA Run / bat 脚本）会刷出全表查询结果（曾误以为是"生产环境查到 dev 数据"）。
   - 处理：① `log-impl` 改为 `org.apache.ibatis.logging.slf4j.Slf4jImpl`，SQL 交由 slf4j→logback；② 原 `application.yml` 的 `logging.level.top.yms.xterm: debug` 迁移到 `logback.xml` 的 `<logger name="top.yms.xterm" level="debug"/>`；③ `logback.xml` 的 `root` 只挂 `FILE` appender（`STDOUT` 不挂），因此控制台无任何日志、全部写入 `C:\logs\my-xterm-server\my-xterm-prov-*.log`。
   - 验证：新 jar 启动后控制台 0 行 SQL，日志文件正常写入。若需临时在控制台调试 SQL，把 `log-impl` 改回 `StdOutImpl` 即可。
   - 注意：改源码配置后必须 `mvn package` 重新打 jar 并覆盖部署目录 `D:\usr\local\my-xterm-server\my-xterm-server.jar`，否则脚本仍跑旧配置（旧 jar 内是 `StdOutImpl` + `active: dev`）。
8. **日志路径按环境动态配置**：原 `logback.xml` 顶部 `<property name="LOG_HOME" value="C:\logs\my-xterm-server\">` 写死目录、文件名前缀也写死 `my-xterm-dev`（曾靠手改部署 jar 内的配置区分 dev/prod，易出错）。
   - 方案：`logback.xml` 改名为 **`logback-spring.xml`**（Spring Boot 专属文件名，由其亲自加载，才支持 `<springProperty>`/`springProfile>`；普通 `logback.xml` 由 logback 在 Spring 容器初始化前加载，读不到 yml 属性）。用 `<springProperty scope="context" name="LOG_HOME" source="log.home" defaultValue="..."/>` 和 `LOG_PREFIX`←`log.file-prefix` 注入变量，`fileNamePattern` 用 `${LOG_HOME}/${LOG_PREFIX}-%d{yyyy-MM-dd}.%i.log`。
   - 各环境 yml 配置：`application-dev.yml` 加 `log.home: C:/logs/my-xterm-server` + `log.file-prefix: my-xterm-dev`；`application-yyprd.yml` 加同名 + `my-xterm-prov`。路径用 `/` 兼容 Windows/Linux，部署 Linux 时把 `home` 改为如 `/var/log/my-xterm-server` 即可。命令行 `--log.home=... --log.file-prefix=...` 也可覆盖（优先级高于 yml，适合临时验证/运维）。
   - 旧 `logback.xml` 改名为 `logback.xml.bak` 保留（两份同时存在会冲突）。同步 `target/classes`（删旧 xml、加新 xml 与改后 yml），`mvn package` 重新打包并覆盖部署 jar。
   - 验证：临时实例带 `--log.home=/tmp/logtest --log.file-prefix=probe-prefix` 启动，日志生成为 `probe-prefix-2026-12-17.0.log` 且默认目录无该文件，证明动态注入生效；临时实例已按端口精确停止。
9. **生产环境跨域（CORS Missing Allow Origin）**：生产前端经 nginx 在 `http://localhost:9092` 提供（nginx server listen 9092 → `D:/usr/local/view-resource/myxtermview/dist`），API 走 `http://api.myxterm.yms.top`，属跨域。浏览器 OPTIONS 预检被后端拒绝——`application-yyprd.yml` 的 `cors.allowed-origins` 只配了 5173，不含 9092，返回 `403 Invalid CORS request`。
   - 修复：`application-yyprd.yml` 白名单追加 `http://localhost:9092,http://127.0.0.1:9092`（保留 5173 便于调试）；以后若前端改用正式域名在此追加即可。
   - 验证：OPTIONS 预检（Origin=9092）由 403 变 200 且返回 `Access-Control-Allow-Origin: http://localhost:9092` 等完整头。
   - 排查要点：`cors.allowed-origins` 由 `WebConfig.addCorsMappings` 读取（`allowedOriginPatterns` + `allowCredentials(true)`）；跨域拒绝不写业务日志，需用 `curl -X OPTIONS -H "Origin: ..."` 直接验证。
   - 后续改造（2026-12-23）：跨域配置迁移为 `GlobalCorsConfig`（`CorsFilter` Bean），配置项改为 `cors.allowed-hosts` × `cors.allowed-ports` 笛卡尔积组装 Origin（并自动追加本机 IP `HostIPUtil.getLocalIP()`），另配 `cors.allowed-method`；`WebConfig` 不再管 CORS。各环境 yml：dev `hosts=127.0.0.1,localhost / ports=5173`；yyprd `ports=9092,5173`；prd60 `hosts=127.0.0.1,localhost,10.240.32.60 / ports=9092`。
9. **"dev 数据出现在生产界面"的排查（配置本身无误）**：生产页面（localhost:9092）曾显示 dev 库才有的分组（dev/test/国际打包），而 `my_xterm_prov` 三表全空。
   - 结论：这是**重启过程中的旧状态/遗留连接**，不是配置错误。证据链：① 源码与 `target/classes` 的 `application-yyprd.yml` 均指向 `my_xterm_prov`，无 JVM 参数、无环境变量覆盖；② 生产日志显示 `profile=yyprd`、Hikari 连接池 9 条连接全部指向 `my_xterm_prov`；③ 曾有一次 `admin/admin123` 登录返回 dev 库 admin 的 id（2133093591554654209），紧接着重启后再登录返回 **401**（prd 库空、无此用户），证明旧实例连 dev、新实例连 prd；④ processlist 中残留一条 idle 的 `my_xterm` 连接（62215，time 递增），是旧进程遗留、非当前池在用。
   - 排查手法：`SELECT id,db,host FROM information_schema.processlist WHERE db LIKE 'my_xterm%'` + `netstat -ano | grep :3306` 定位连接属于哪个 PID；用生产域名登录看返回 user.id 属于哪个库可一锤定音。
   - 处理：确保只有一个生产实例在运行，重启后确认连接池全部指向 prd 库；前端强制刷新（清 localStorage）避免旧 token / UI 状态残留。
10. **【真正根因】schema.sql 硬编码 `USE my_xterm` 导致多环境串库**：上一条观察到的"dev 数据串到生产"，根因是 `schema.sql` 开头写了 `CREATE DATABASE IF NOT EXISTS my_xterm; USE my_xterm;`，且兼容语句里 `TABLE_SCHEMA='my_xterm'`。
   - 机制：`spring.sql.init.mode=always` 执行 schema.sql 时，`USE my_xterm` 把连接池连接的当前库切到 dev 库；sql.init 与业务共用同一 Hikari 连接池，且连接归还后当前库不复位，导致之后 `DataInitializer` 的 `userMapper.selectCount/insert` 全落在 dev 库——所以 prd 库建了表却永远 0 行，admin 一直被插进 dev 库。
   - 修复：删除 schema.sql 的 `CREATE DATABASE` / `USE`（目标库由各环境 `spring.datasource.url` 决定：dev=my_xterm、yyprd=my_xterm_prov，库需预先建好）；`TABLE_SCHEMA='my_xterm'` 改为 `TABLE_SCHEMA=DATABASE()`。已同步源码、`target/classes`、部署 jar 三处。
   - 验证：修复后以 yyprd 启动，prd 库自动创建 admin（id 全新、create_time 当场），生产域名/端口登录返回 200 且 userId 属于 prd 库。
   - 教训：**schema.sql 里禁止写 `USE <固定库名>`**（多环境必串库）；建库留给外部初始化或用 `${}` 占位，库名判断用 `DATABASE()`。

---

## 11. 安全提示与后续演进

**当前限制（上线前必须处理）**

- SSH 主机密钥校验使用 `PromiscuousVerifier`（接受任意密钥），存在中间人风险，仅适合可信内网/测试环境。生产应改为 `KnownHostsVerifier` 或首连信任+指纹确认机制。
- `jwt.secret` 与 `crypto.aes-key` 为开发默认值，生产环境必须改为独立密钥并通过环境变量注入；一旦更换 AES 密钥，历史加密凭据将无法解密。
- `session.export.include-credentials=true` 时，导出 JSON 含服务器密码/私钥**明文**，任何拿到文件的人都可能直接登录目标主机。本地可信环境可用；生产建议设为 `false`，并在前端提示中明确风险。
- 当前无细粒度 RBAC（`role` 字段已预留但未用于鉴权），无操作审计日志。

**可演进方向**

- 操作审计：记录谁在何时对哪台主机执行了什么命令（可结合 WebSocket 输入流）。
- 图形协议：X11 / RDP / VNC 建议集成 Apache Guacamole，不重复造轮子。
- 会话共享/协作：多个 WS 客户端订阅同一 `terminalId`，广播输出。
- 凭据托管：接入 Vault 或 SSH Agent，避免应用侧长期持有明文密钥。
- 在线状态从「进程内 Map + Redis 标记」升级为多实例共享的注册中心，支持水平扩展。

---

## 12. 验证记录

已在本地实测通过：

- 后端 `mvn -DskipTests compile` 零错误；前端 `npm run build` 通过。
- 登录鉴权与 401 拦截；多用户隔离（admin 看到 1 个会话，新注册用户看到 0 个）。
- 会话/分组 CRUD；越权连接他人 `hostId` 被正确拦截。
- 使用测试服务器 `10.240.32.60:22`（root）完成 SSH 连接、登录 banner 接收、命令 `echo` 回显。
- SFTP 列目录；Vite 代理下的 WebSocket 链路（`/api` 与 `/ws` 均正常转发）。
- 域名方案：dev 域名 `api.myxtermtest.yms.top` → nginx → 后端 8020，REST 登录返回正常业务 JSON；WebSocket（upload-progress）经域名握手升级到 `101`（直连 8020 同为 101，行为一致）。prod 域名 `api.myxterm.yms.top` → nginx → 9020（配置已就绪，后端按 prd profile 启动即可）。
