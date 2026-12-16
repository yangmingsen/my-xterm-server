# MyXterm Server

Web SSH 远程终端后端，仿 MobaXterm 功能。技术栈：**Java 21 + Spring Boot 3.4 + MyBatis-Plus 3.5.7 + MySQL 5.7 + Redis 6 + SSHJ + JWT**。

配套前端：`D:\Project\personal\Vue\my-xterm-view`（Vue3 + Vite + xterm.js）。

## 环境

- JDK：`D:\usr\local\jdk-21.0.6`
- Maven：IDEA 2021.2.2 自带（`C:\Program Files\JetBrains\IntelliJ IDEA 2021.2.2\plugins\maven\lib\maven3\bin\mvn`）
- MySQL：`localhost:3306`，root / ymsyms，库 `my_xterm`（首次启动自动建表）
- Redis：`localhost:6379`，密码 redis123456，使用 **DB6** 记录在线会话

> 注意：本环境存在 `SERVER__PORT=60030` 环境变量会覆盖配置文件的端口。
> 用命令行启动时需显式指定 `--server.port=18090`（见下方），或在 IDEA Run Configuration 里配置。

## 启动

```bash
export JAVA_HOME=/d/usr/local/jdk-21.0.6
export PATH="$JAVA_HOME/bin:$PATH"
cd /d/Project/personal/Java/my-xterm-server
mvn -DskipTests -Dspring-boot.run.arguments="--server.port=18090" spring-boot:run
```

前端：

```bash
cd /d/Project/personal/Vue/my-xterm-view
npm run dev     # http://localhost:5173，已配置 /api 与 /ws 代理到 18090
```

## 默认账号

- 管理员：`admin` / `admin123`（首次启动自动创建）
- 也支持在登录页注册新用户，各用户的会话/分组完全隔离。

## 功能

- 多用户：注册/登录，JWT 认证（HS512，7 天有效），BCrypt 密码加密
- 会话管理：新建/编辑/删除 SSH 会话，按用户隔离；密码/私钥用 AES-GCM 加密入库，接口不返回明文
- 会话分组：仿 MobaXterm 左侧文件夹，支持增删改，删分组时会话自动移到未分组
- SSH 终端：WebSocket 双向转发，Java 21 虚拟线程处理读循环，支持窗口 resize、心跳、断线重连、在线状态（Redis）
- SFTP 文件管理：列目录、上传、下载、新建目录、删除、重命名（短连接方式）
- 认证方式：密码 / 私钥（OpenSSH、PKCS8，支持口令）

## WebSocket 协议

端点：`ws://host:port/ws/terminal?token=<JWT>`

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

## 包结构

```
top.yms.xterm
├── common/       统一响应 R
├── config/       MyBatis-Plus / CORS+拦截器 / WebSocket / 自动填充 / 初始化账号
├── controller/   Auth / Host / Group / File(SFTP)
├── dto/ vo/      请求/响应对象
├── entity/       User / HostGroup / Host
├── exception/    业务异常 + 全局处理
├── interceptor/  JWT 认证拦截器
├── mapper/       MyBatis-Plus BaseMapper
├── service/      业务逻辑（impl 子包）
├── ssh/          TerminalSession(SSHJ) / SshSessionManager / SftpService
├── util/         JwtUtil / AesUtil / UserContext
└── websocket/    TerminalWebSocketHandler / 握手认证
```

## 验证记录

已实测通过：登录/鉴权(401)、多用户隔离、会话 CRUD、SSH 连接与命令回显（10.240.32.60）、越权拦截、SFTP 列目录、Vite 代理下的 WebSocket、前端 npm build。

## 安全提示

生产环境请修改 `application-dev.yml` 中的 `jwt.secret` 与 `crypto.aes-key`，并为 SSH 主机密钥启用真正的校验（当前使用 `PromiscuousVerifier` 接受任意主机密钥，仅适合可信内网/测试环境）。
