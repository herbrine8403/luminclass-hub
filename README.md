# LuminClass Hub

课堂记录的服务端。桌面端把每节课的转写、摘要、截图推上来，这里存下来，用网页看、搜、导出、给家长看。

单机部署，一个管理员，一个 SQLite 文件。为「一台安卓手机 + PRoot Ubuntu」这种环境写的，`-Xmx384m` 能跑。

## 0.3.0 是一次重写

0.2.x 把一节课的几百条转写内嵌在一条 JSON 里，每次列表都要全量解析；生成终稿直接在 HTTP 线程里调模型，点一下全站转圈。0.3.0 换成 SQLite + 异步任务队列 + Vue 前端，接口重做成 `/api/v2`，旧的 `/api/*` 保留兼容。

升级时旧数据会自动导入（见[升级](#升级)），原文件不删。

| | 0.2.x | 0.3.0 |
|---|---|---|
| 存储 | 每节课一个 JSON 文件 | SQLite（WAL），FTS5 全文索引 |
| 列表性能 | 随数据量线性变慢 | 300 节 P95 4.6ms |
| 生成报告 | 阻塞请求线程 | 任务队列 + 进度轮询 |
| 鉴权 | 共享 Key，可走 URL 参数 | 管理员 Cookie 会话 + 设备 token |
| 检索 | 无 | 中文 2 字 LIKE / 3 字以上 FTS5 |
| 前端 | 单文件 840 行 | Vue 3 + Vite，58KB gzip |

## 跑起来

需要 Java 21+。

```bash
java -Xmx384m -XX:ActiveProcessorCount=2 -Duser.timezone=Asia/Shanghai \
     -jar luminclass-hub-0.3.0.jar
```

默认端口 8080。首次启动会在控制台打印一个随机管理员密码：

```
==================================================
  首次启动，管理员密码：k7m2xq9f
  打开网页用它登录，并立刻在设置里改掉
==================================================
```

打开 `http://<机器IP>:8080`，用这个密码登录，然后在「设置 → 安全」改掉。没改之前每页顶部都会提醒——控制台日志谁都能看。

### 环境变量

| 变量 | 默认 | 说明 |
|---|---|---|
| `PORT` | `8080` | 监听端口 |
| `LUMINCLASS_DATA` | `./data` | 数据目录，`luminclass.db` 在这里 |
| `LUMINCLASS_API_KEY` | 空 | 兼容 0.2.x 采集端的共享 Key，**不设更安全** |

时区在代码里固定为 `Asia/Shanghai`：PRoot 里经常没有 `/etc/localtime`，日期差一天是最难查的那类 bug。

### 安卓 / PRoot 上的建议参数

```bash
java -Xmx384m -XX:ActiveProcessorCount=2 -XX:+ExitOnOutOfMemoryError \
     -Duser.timezone=Asia/Shanghai -Dfile.encoding=UTF-8 \
     -jar luminclass-hub-0.3.0.jar
```

内存别往上加。384MB 堆 + WAL，够 3000 节课；给 1GB 只会让系统更早把进程杀掉。

## 从 0.2.x 升级

1. 停掉旧进程
2. 把新 jar 放进同一个目录，`data/` 保持不动
3. 启动

启动时会做两件事：

- **建表**：`meta.schema_version` 从 1 逐级升到当前版本，每级一个事务，失败即回滚
- **搬旧账**：`data/sessions/<日期>/<id>.json` 里的记录一次性导入 SQLite，写 `meta.legacy_imported=1` 打标，**原文件不删不改名**

日志里会有一行 `已从旧 JSON 目录导入 N 节课`。想重跑导入就删掉 `meta` 表里 `legacy_imported` 那一行。

升级后旧接口 `/api/*` 仍然可用（采集端不用动），但网页全部走 `/api/v2`。

## 数据

单个 SQLite 文件 `data/luminclass.db`，加 WAL 的两个附属文件。备份用 `VACUUM INTO`（设置页「立即备份数据库」就是这个），不要在运行时直接 `cp`。

主要表：

| 表 | 内容 |
|---|---|
| `lessons` | 一节课一行：班级、科目、日期、节次、语音时长、摘要 |
| `segments` | 转写分段，含 FTS5 影子表 `segments_fts` |
| `shots` | 截图索引（文件在桌面端上传的目录里） |
| `marks` | 课堂上打的重点/疑问标记 |
| `assignments` | 作业，手动加或从转写里规则抽取 |
| `digests` | 日报 / 周报终稿 |
| `jobs` | 异步任务：`pending → running → done/failed` |
| `shares` | 分享链接（token、口令哈希、有效期） |
| `devices` | 采集端凭证（只存 token 的 SHA-256） |
| `audit` | 操作留痕 |

删除是软删除（`lessons.deleted_at`），列表默认过滤。硬删除只能改库或清库重导。

## 接口

全部返回 JSON。错误统一是：

```json
{ "ok": false, "code": "unauthorized", "message": "请先登录", "hint": "打开首页输入管理员密码" }
```

`code` 给程序判断，`message` 给人看，`hint` 给下一步动作。

### 管理员（Cookie 会话）

| 方法 | 路径 | 用途 |
|---|---|---|
| POST | `/api/v2/auth/login` | 密码换会话，7 天有效 |
| POST | `/api/v2/auth/logout` | 销毁会话 |
| POST | `/api/v2/auth/password` | 改密码 |
| GET | `/api/v2/me` | 是否已登录、版本、是否还在用初始密码 |
| GET | `/api/v2/lessons` | 列表，游标分页（`cursor` / `limit`） |
| GET | `/api/v2/lessons/{id}` | 详情 |
| GET | `/api/v2/lessons/{id}/segments` | 转写，`afterSeq` 增量拉 |
| PATCH | `/api/v2/lessons/{id}` | 改摘要、备注、科目、节次 |
| DELETE | `/api/v2/lessons/{id}` | 软删除 |
| PATCH | `/api/v2/segments/{id}` | 改错字 |
| GET | `/api/v2/search?q=` | 检索，`q` 至少 2 字 |
| GET/POST | `/api/v2/marks` | 标记 |
| GET/POST | `/api/v2/assignments` | 作业 |
| POST | `/api/v2/assignments/extract` | 从某天转写里抽作业（幂等） |
| GET | `/api/v2/classes` `/api/v2/stats/*` | 班级与统计 |
| GET/POST | `/api/v2/digests` | 读报告 / 提交生成任务 |
| GET | `/api/v2/jobs/{id}` | 任务进度 |
| GET/POST | `/api/v2/shares` | 分享链接 |
| POST | `/api/v2/ask` | 带引用的问答 |
| GET/POST | `/api/v2/settings` | DeepSeek 配置、额度 |
| POST | `/api/v2/settings/test` | 真发一次极小请求验证 Key |
| GET/POST | `/api/v2/devices*` | 设备配对、吊销 |
| GET/POST | `/api/v2/export` `/import` `/backup` | 导出、导入、备份 |

### 采集端（Bearer token）

| 方法 | 路径 | 用途 |
|---|---|---|
| POST | `/api/v2/ingest` | 写一节课（幂等，同 id 整条替换） |
| POST | `/api/v2/ingest/batch` | 批量，一次最多 50 条 |

设备 token 只能写，读不到任何课堂内容。这是故意的：采集端在教室电脑上，泄露概率比这边高。

### 访客（无需登录）

`GET /s/{token}` —— 家长只读页，服务端渲染 HTML。带口令的链接会先出输入框，`POST /s/{token}` 校验。

页面只含摘要、重点标记、作业。**原始转写默认不给**，只有创建链接时显式勾了「附带完整实录」才带。

## 检索为什么分两条路

FTS5 用 `trigram` 分词器，不依赖外部分词库，代价是查询串必须 **≥ 3 个字符**：

| 查询 | FTS5 | LIKE |
|---|---|---|
| `浮力`（2 字） | 0 | 命中 |
| `阿基米德` | 命中 | 命中 |

所以 2 字走 `LIKE`，3 字以上走 FTS5，1 字直接提示用户多打一个字。不写进代码，上线第一天就会被「搜不到浮力」投诉。

## 问答为什么不是 RAG

没有向量库。一学期转写几十万字，手机上跑 embedding 既慢又占内存，而 FTS5 已经能覆盖「我记得他讲过浮力」这类问题。

值钱的是**引用**：答案里每个结论都带 `[1]`，点一下跳回那节课的第几分钟。老师能核对，才敢用。

中文没有空格，问题先切成 2~3 字滑窗 + 停用词，取权重最高的 10 个词检索、按命中词数排序。切词那里有个坑：**不能只按词长取前 N 个**，「浮力那节课老师是怎么解释的」的 3 字滑窗有十个，会把「浮力」挤掉，结果零命中。

没配模型也能用：直接把最相关的四句原话列出来，标好出处。

## 分享与合规

默认只给自己看。一旦把链接发给家长，性质就变了——这是唯一需要想清楚的开关。

所以：

- 分享默认关闭，创建时才生成
- 默认不含原始转写
- 链接可设口令、可设有效期、可随时撤销
- 响应头带 `X-Robots-Tag: noindex` 和 `Referrer-Policy: no-referrer`

## 安全须知

- `data/settings.json` 里的 DeepSeek Key 是**明文**，目录权限自己管好
- 公网必须走 HTTPS。局域网内 Cookie 的 `Secure` 是关的（`http://192.168.x.x` 也能登录），别把 8080 直接映射到公网
- 用 cloudflared 之类的隧道，不要端口转发
- 登录失败 5 次锁 10 分钟，锁在内存里，重启清零
- 会话 7 天过期，HMAC 签名，没有服务端 session 表

## 开发

```bash
# 后端
gradle build          # 产物在 build/libs/

# 前端（改了 web/ 之后必须执行，否则 jar 里还是旧页面）
cd web
npm ci
npm run build
cp -r dist/* ../src/main/resources/web/
```

`src/main/resources/web/` 里放的是构建产物，提交进仓库是为了让没装 Node 的环境也能直接 `gradle build` 出可用 jar；CI 会重新构建一遍覆盖它。

回归脚本覆盖 61 项：数据层、页面资源、报告并发、分享越权、检索召回、权限收口。

## 许可

私有项目，未开源。
