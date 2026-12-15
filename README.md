# TransferDB

把 MySQL 数据导出为另一种数据库可直接执行的 SQL 脚本。输入 MySQL 连接信息、选择目标方言，即可按条件筛选表和数据，导出 **DDL + 数据** 或 **纯数据**。

- 命令行：适合脚本化、定时备份、CI 迁移
- Web 界面：填连接 → 测试 → 勾选表/条件 → 预览 → 导出下载
- 7 种目标方言：MySQL、PostgreSQL、KingbaseES（人大金仓）、Oracle、SQL Server、SQLite、达梦 DM8

## 功能

| 能力 | 说明 |
| --- | --- |
| 按表导出 | `--table` 可重复或用逗号分隔，也可 `--all-tables` |
| 条件过滤 | 每张表独立的 `WHERE / LIMIT / OFFSET / ORDER BY / 列选择` |
| DDL 开关 | `--ddl/--no-ddl`，可控制 DROP、索引、外键、注释、自增、建 schema |
| 数据开关 | `--data/--no-data`，支持批量 INSERT、事务、upsert、按行数分批提交 |
| 输出 | 单文件、每表一个文件、gzip 压缩、预览 |
| 类型处理 | unsigned、enum/set、JSON、BIT、BLOB、日期时间、DECIMAL 等按目标方言映射 |
| 大字段 | Oracle CLOB/BLOB 超过内联阈值时自动生成 PL/SQL `DBMS_LOB` 分块写入 |
| 导出校验 | 默认导出后按 WHERE/LIMIT/OFFSET 回查源表行数并逐表比对，同时输出文件 SHA-256；`--no-verify` 关闭 |

## 快速开始

要求：JDK 17+ 与 Maven 3.9+（仓库没有附带 `mvnw`，直接用系统 `mvn`）。

```bash
mvn -q -DskipTests package
java -jar target/transfer-database.jar --help
```

> 依赖默认下载到 `~/.m2`；想把依赖留在仓库内可加 `-Dmaven.repo.local=.m2repo`。

### 最简导出

```bash
java -jar target/transfer-database.jar export \
  --host 127.0.0.1 --port 3306 --user root --password '你的密码' \
  --database demo --target postgresql --all-tables \
  --out demo-pg.sql
```

密码也可以放在环境变量里，避免出现在命令历史：

```bash
export TRANSFERDB_PASSWORD='你的密码'
java -jar target/transfer-database.jar export --host 127.0.0.1 --user root \
  --database demo --target sqlite --all-tables --out demo.sqlite.sql
```

### 按条件导出

```bash
java -jar target/transfer-database.jar export \
  --host 127.0.0.1 --user root --password "$TRANSFERDB_PASSWORD" \
  --database shop --target mysql \
  --table orders --where "created_at >= '2024-01-01' AND status = 'paid'" \
    --order-by "id DESC" --limit 1000 \
  --table users --where "id IN (SELECT user_id FROM orders WHERE amount > 100)" \
  --no-ddl --out paid-orders.sql
```

`--table` 之后紧跟的 `--where/--limit/--offset/--order-by/--columns` 只作用于最近一张表；`--columns "id,name"` 可只导出部分列。

### 纯 DDL / 纯数据

```bash
# 只要建表语句
java -jar target/transfer-database.jar export ... --no-data --out schema.sql

# 只要数据（含事务和列名）
java -jar target/transfer-database.jar export ... --no-ddl --out data.sql
```

### 导出后校验

默认会按每张表的 `WHERE/LIMIT/OFFSET` 回查 MySQL 并比对导出行数，打印 `校验: X/Y 张表行数一致`，同时给出文件 SHA-256；行数不一致或源表计数失败会逐表提示。批量导入前、CI 里可用它做快速自检：

```bash
java -jar target/transfer-database.jar export ... --out demo.sql
# 校验: 4/4 张表行数一致
# SHA-256: 2eddf4f6...
```

`--no-verify` 可跳过回查（源表很大时可省一次 COUNT）。

### 配置 JSON

```bash
java -jar target/transfer-database.jar export --config export.json
```

```json
{
  "source": {
    "host": "127.0.0.1", "port": 3306,
    "user": "root", "password": "root", "database": "demo",
    "params": "useSSL=false&serverTimezone=Asia/Shanghai"
  },
  "dialect": "postgresql",
  "tables": [
    {"name": "users", "where": "id <= 100", "columns": ["id", "name", "email"]}
  ],
  "includeDdl": true,
  "includeData": true,
  "ddl": {"dropIfExists": true, "includeIndexes": true, "includeComments": true},
  "data": {"batchSize": 500, "transaction": true, "upsert": false, "verify": true},
  "output": {"file": "exports/users.sql", "gzip": false}
}
```

## Docker 运行

仓库自带 [`Dockerfile`](Dockerfile)（多阶段：Maven 编译 + JRE 运行）和 [`docker-compose.yml`](docker-compose.yml)（应用 + 演示用 MySQL 8.0）。

### 一键启动（应用 + 演示库）

```bash
docker compose up -d --build
# 打开 http://127.0.0.1:8080
```

Web 界面里的源库填：主机 `mysql`、端口 `3306`、用户 `root`、密码 `root`、数据库 `demo`（`mysql` 是 compose 服务名，容器间直接解析；演示数据来自 `docker/init.sql`）。

```bash
docker compose logs -f app    # 看日志
docker compose down           # 停止（加 -v 连演示库数据一起删）
```

### 只跑应用

```bash
docker build -t transfer-database:1.0.0 .
docker run --rm -p 8080:8080 -v "$PWD/exports:/app/exports" transfer-database:1.0.0
```

### 容器内跑 CLI

```bash
docker run --rm transfer-database:1.0.0 dialects
docker run --rm -v "$PWD/exports:/app/exports" -e TRANSFERDB_PASSWORD=你的密码 \
  transfer-database:1.0.0 export --host 192.168.1.10 --user root --database demo \
  --target postgresql --all-tables --out /app/exports/demo-pg.sql
```

密码用 `-e TRANSFERDB_PASSWORD=...` 传，避免留在命令行历史和镜像层里。

### 容器注意事项

- 镜像以非 root 用户（uid/gid 1001）运行，`/app/exports` 已声明为 volume，compose 挂载到宿主机 `./exports`。
- Web 模式默认只监听 `127.0.0.1`，容器内必须 `--bind 0.0.0.0`（镜像默认命令已带上）。
- 镜像自带 `HEALTHCHECK`（探测 `/api/dialects`）；compose 中 `app` 会等 `mysql` 健康后再启动。
- 默认命令是 `web`，要跑别的子命令直接覆盖，例如 `docker run --rm transfer-database:1.0.0 export --help`。

## Web 界面

```bash
java -jar target/transfer-database.jar web --port 8080
# 打开 http://127.0.0.1:8080
```

1. 填写主机、端口、用户、密码、数据库，点击「测试连接」；成功后会自动列出数据库。
2. 选择目标方言与选项，点击「加载表」。
3. 勾选表，填写 WHERE / LIMIT / ORDER BY，选择 DDL/数据。
4. 「预览 SQL」确认结果，或「导出」后台生成后下载；「文件名」只填文件名时写入「输出目录」下，填绝对路径则按其位置保存。

页面会记住除密码外的常用设置（localStorage）。默认只监听 127.0.0.1；如需局域网访问使用 `--bind 0.0.0.0`，并自行做好访问控制。

### HTTP API

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET | `/api/dialects` | 方言列表 |
| POST | `/api/test` | 测试连接，body 为 source 对象 |
| POST | `/api/tables` | 列出表，body `{"source": {...}}` |
| POST | `/api/export` | 预览（`output.preview=true`）或异步导出（返回 `jobId`） |
| GET | `/api/jobs/{id}` | 查询任务进度/结果 |
| GET | `/api/jobs/{id}/download` | 下载导出文件 |

## 目标方言

| ID | 数据库 | 关键语法 |
| --- | --- | --- |
| `mysql` | MySQL / MariaDB | 反引号、`AUTO_INCREMENT`、`ENGINE=InnoDB`、`COMMENT` 内联 |
| `postgresql` | PostgreSQL 10+ | `GENERATED ... AS IDENTITY`、`jsonb`、`bytea`、`COMMENT ON` |
| `kingbase` | KingbaseES | 兼容 PostgreSQL 语法 |
| `oracle` | Oracle 11g+ | `NUMBER/VARCHAR2(n CHAR)/CLOB/BLOB`、`HEXTORAW`、PL/SQL 大字段写入 |
| `sqlserver` | SQL Server | `[标识符]`、`IDENTITY(1,1)`、`NVARCHAR(MAX)`、扩展属性注释 |
| `sqlite` | SQLite | 无 schema 前缀、`INTEGER PRIMARY KEY AUTOINCREMENT` |
| `dm` | 达梦 DM8 | `NUMBER/VARCHAR/CLOB/BLOB`、`IDENTITY(1,1)`、`COMMENT ON`、自动 `CREATE SCHEMA`、`SET IDENTITY_INSERT`、`DROP TABLE IF EXISTS` |

### upsert 支持矩阵

`--upsert` 对 7 种方言都生效，按目标语法自动选择方式：

| 方言 | 生成语法 |
| --- | --- |
| MySQL / MariaDB | `INSERT ... ON DUPLICATE KEY UPDATE col=VALUES(col)` |
| PostgreSQL / Kingbase | `INSERT ... ON CONFLICT (主键) DO UPDATE SET col=EXCLUDED.col` |
| SQLite | `INSERT ... ON CONFLICT (主键) DO UPDATE SET col=excluded.col` |
| Oracle / 达梦 DM8 | 逐行 `MERGE INTO ... USING (SELECT ... FROM dual) ... WHEN MATCHED THEN UPDATE ... WHEN NOT MATCHED THEN INSERT ...` |
| SQL Server | 逐行 `MERGE INTO ... USING (SELECT ...) AS s ...`（自增列自动包 `SET IDENTITY_INSERT`） |

无主键表会退化为普通 INSERT；Oracle/达梦含超大 LOB 的行在 upsert 模式下仍走普通 INSERT（LOB 写入无法放进 MERGE 的 SELECT 字面量）。

### 类型映射示例（MySQL 源）

| MySQL | PostgreSQL | Oracle | SQL Server | SQLite |
| --- | --- | --- | --- | --- |
| `BIGINT UNSIGNED`（自增） | `bigint` + IDENTITY | `NUMBER(20)` + IDENTITY | `bigint` + IDENTITY | `INTEGER` + AUTOINCREMENT |
| `TINYINT(1)` | `boolean` | `NUMBER(3)` | `smallint` | `INTEGER` |
| `ENUM/SET` | `varchar(n)` | `VARCHAR2(n CHAR)` | `nvarchar(n)` | `TEXT` |
| `JSON` | `jsonb` | `CLOB` | `nvarchar(max)` | `TEXT` |
| `BLOB` | `bytea` | `BLOB` | `varbinary(max)` | `BLOB` |
| `BIT(8)` | `bit(8)` | `NUMBER(20)` | `varbinary(1)` | `INTEGER` |
| `DATETIME` | `timestamp` | `TIMESTAMP` | `datetime2(7)` | `TEXT` |

## 实测验证

- `mvn test`：47 个测试（46 个通过 + 1 个可选的真实 SQL Server 回灌测试；未设置 `TRANSFERDB_SQLSERVER_URL` 时该测试自动跳过）。
- 以下 SQLite / PostgreSQL / MySQL / Oracle 四条为本轮（2026-12）用真实数据库重新执行的结果；达梦条目为此前轮次的真机结果，本轮未重跑（改动不涉及 DM 输出）。
- **SQLite**：导出的脚本用 JDBC 执行两遍（`PRAGMA foreign_keys` 开启），4 张表 11 行、2 个外键、中文/换行/`O'Reilly`/BLOB/JSON/BIT/ENUM/日期时间逐项与源库一致，重跑仍成功。
- **PostgreSQL 16**：把 `--target postgresql --fks --drop` 的脚本用 `psql -v ON_ERROR_STOP=1` 执行到真实 PG 16，0 错误，4 张表 11 行、2 个外键、`jsonb`/`bytea`/`bit(8)`/中文全部正确，同一脚本重跑幂等。修复了 `BIGINT UNSIGNED` 自增列与普通列类型不一致导致外键无法创建的问题。
- **MySQL 8.4**：`--target mysql` 脚本用 `mysql --default-character-set=utf8mb4` 导入全新的 MySQL 8.4 实例，4 张表 11 行逐字段一致。
- **Oracle XE 21c**：`--target oracle --fks --drop` 脚本用 sqlplus 执行到真实 Oracle 21c，0 错误，4 张表 11 行、2 个外键、JSON/中文/emoji/BLOB/CLOB 正确，同一脚本重跑幂等。修复了 `DEFAULT` 必须在 `NOT NULL` 之前、以及 `--drop` 在空库报 `ORA-00942` 的问题。
- **SQL Server（Azure SQL Edge 15，T-SQL 兼容）**：此前已在真实 Azure SQL Edge 上回灌通过（DDL+数据、中文、JSON、VARBINARY、BIT、IDENTITY；`--upsert` 的 `MERGE` 二次执行行数不变、被改字段正确更新）。本轮因镜像下载（`mcr.microsoft.com` 限速）无法重跑真机；本轮修复的 `BIGINT UNSIGNED` → `bigint` 映射由 `DialectDdlTest` 覆盖，未在真机验证。复现方式：
  ```bash
  docker run -d --name transferdb-mssql -e ACCEPT_EULA=Y \
    -e MSSQL_SA_PASSWORD='Str0ng!Passw0rd' -p 14333:1433 mcr.microsoft.com/azure-sql-edge:latest
  TRANSFERDB_SQLSERVER_URL='jdbc:sqlserver://127.0.0.1:14333;encrypt=false;trustServerCertificate=true' \
    ./mvnw -Dtest=SqlServerRoundTripTest test
  ```
- **达梦 DM8**：`docker/dm8_single` 镜像（DM8 2024-10 版）真机验证通过：`export --target dm --fks --drop` 生成的脚本用 disql 执行，24 条语句 0 错误，4 张表 11 行数据、主键/外键、identity 原值、中文/emoji/BLOB/JSON/保留字全部正确；同一脚本重跑仍成功（幂等）。细节见 [`dm8-verification.md`](dm8-verification.md)。
- **KingbaseES**：没有可公开拉取的官方镜像，因此未在真实 KingbaseES 上执行；`--target kingbase` 生成的脚本在 PostgreSQL 16 上完整执行通过（语法兼容 PostgreSQL），仍建议上线前在真实 KingbaseES 空库试跑。
- 行数校验只比行数，不比对字段内容；需要逐字节校验时请核对输出的 SHA-256。

> 中文乱码提示：用 `mysql` 客户端导入 SQL 文件时加 `--default-character-set=utf8mb4`，否则可能被按 latin1 解释造成二次编码。

## 限制与注意事项

- 目标库/schema 需提前存在（默认会生成 `CREATE SCHEMA/TABLE`，但 Oracle 的 schema 通常等同于用户，需先建用户）。可用 `--no-create-schema` 关闭建 schema。
- `--schema NAME` 只影响**目标** DDL 的 schema 前缀，不会改变源库读取（源库一律读 `--database` 指定的库）。
- `--fks` 生成的外键 `ALTER TABLE` 统一放在数据之后（DM/Oracle 建外键不要求数据先存在，但这样能避免建表顺序或数据引用导致的中断）。
- `--per-table` 按外键依赖输出 `01-xxx.sql`、`02-xxx.sql`……，外键语句放在最后一个文件的数据之后；请按文件名顺序执行。
- **达梦 DM8**：脚本请用 disql（或 DM 管理工具）执行；`CREATE SCHEMA` 语句在脚本中自带 `/` 块结束符，缺少它 disql 会报 `The script file is not complete`。
- **达梦 DM8 与中文编码**：disql 读脚本文件时默认按 GBK 解析，UTF-8 文件里的中文会把结尾引号吞掉，报 `[-70037] String not integrated`。目标方言为 `dm` 且编码为 UTF-8 时本工具会自动在文件开头写 UTF-8 BOM（disql 见到 BOM 即按 UTF-8 解析）；也可用 `--encoding GBK` 直接输出 GBK 脚本（此时不写 BOM）。实测 1908 表 DDL（10,280 条语句）带 BOM 导入 0 错误。
- **达梦 DM8 与 geom 字段**：DM8 没有原生 `GEOMETRY` 类型，默认把 `geometry/point/linestring/polygon` 等列映射为 `BLOB`，写入 MySQL 的原始几何字节（4 字节 SRID + WKB），几何信息不丢失但不具备空间查询能力。DM 单条 SQL 字面量上限约 65535 字符（`HEXTORAW` 每字节占两个字符），因此二进制/文本超过 16000 字节的行会自动改用 PL/SQL + `DBMS_LOB.WRITEAPPEND` 分块写入，避免 `[-6108] String truncated`。实测 24 KB 多边形 + 30,000 字符文本导入 0 错误、长度逐字节一致。
- **达梦 DM8 的 VARCHAR 长度语义**：`LENGTH_IN_CHAR=0` 的实例（线上常见）上 `VARCHAR(n)` 按**字节**计，MySQL 的 `VARCHAR(100)` 存 34 个中文（102 字节）会报 `[-6169] Column ... out of length`，整条批量 INSERT 失败，表结构建好但一行数据都没有。因此 DM 方言统一输出 `VARCHAR(n CHAR)`（显式按字符计）；`CHAR(n)` 也映射为 `VARCHAR(n CHAR)`（DM 的 `CHAR(n CHAR)` 实测不生效）。两种 `LENGTH_IN_CHAR` 设置下都能正确写入中文。
- **geom 导出为 WKT 文本**：加 `--geometry-format wkt`（网页「geom 列格式」下拉同项）后，几何列改用 MySQL 的 `ST_AsText(...)` 读出 WKT，列类型自动变成文本（DM/Oracle 为 `CLOB`，PostgreSQL 为 `text`，SQL Server 为 `nvarchar(max)`，SQLite 为 `TEXT`，MySQL 为 `longtext`）。适合需要在目标库直接阅读/比对几何的场景；WKT 是文本，超大几何会走 CLOB 分块写入。实测 30,408 字符的多边形导入 DM 后 `DBMS_LOB.GETLENGTH` 与源库 `ST_AsText` 完全一致。
- **达梦 DM8**：`VARCHAR(n)` 默认按**字节**计（`LENGTH_IN_CHAR=0` 的实例），MySQL 按字符计；接近列宽上限的中文/emoji 文本可能报 `Column ... out of length`，必要时建库时设 `LENGTH_IN_CHAR=1` 或自行扩宽。
- **达梦 DM8**：MySQL 的 `DEFAULT ''` 不会出现在 DM DDL 中（DM 中 `''` 等价 NULL），数据本身照常插入。
- **达梦 DM8**：`SET IDENTITY_INSERT` 显式插入自增值后，identity 计数器会被推进到最大值+1，需要「原样重置」时请先 `TRUNCATE` 或用 `ALTER TABLE ... ALTER COLUMN ... SET INCREMENT` 调整。
- 无符号 `BIGINT` 在 PostgreSQL、SQL Server 中统一映射为 `bigint`（identity 列不支持 `numeric`，且外键要求两端类型一致）；超过 2^63-1 的值会被目标库拒绝，需要改用 `numeric(20)` 并自行处理外键。
- **Oracle**：生成的列定义把 `DEFAULT` 放在 `NOT NULL` 之前（Oracle 语法要求）；`--drop` 使用 `BEGIN EXECUTE IMMEDIATE ... EXCEPTION ...` 匿名块并以 `/` 结束，适用于 SQL*Plus；用 JDBC/其他工具执行时请去掉单独的 `/` 行。
- `upsert` 依赖目标表有主键；无主键表会退化为普通 INSERT，Oracle/达梦含超大 LOB 的行也退化为 INSERT。
- 预览行数按“脚本行数”截断，不是按数据行数。
- Web 界面导出为异步任务，大表导出时请保持页面打开直到任务完成。
- 密码只用于本次连接，不写入日志；Web 页面不保存密码。

## 目录结构

```
src/main/java/io/github/foxshelby/transferdb/
  Main.java              # 入口
  cli/Cli.java           # export / web / dialects
  config/                # SourceConfig, ExportRequest, 各类选项
  meta/                  # 表/列/索引/外键元数据
  dialect/               # Dialect 接口 + 7 种方言实现 + Dialects 注册表
  source/MySqlSource.java# JDBC 读取元数据与数据（流式 RowIterator）
  export/                # DdlGenerator, DataGenerator, SqlScriptWriter, ExportService
  web/WebServer.java     # 静态页面 + JSON API + 异步任务
src/main/resources/web/  # index.html / app.js / style.css
docker/init.sql          # 演示库（含中文、BLOB、JSON、BIT、外键等）
```

### 新增一种方言

实现 `Dialect`（通常继承 `AbstractDialect`）：`columnType`、`quote/qualify`、`identityClause`、`stringLiteral/binaryLiteral/bitLiteral` 等，按需覆盖 `preamble/postamble/commentSql`；然后在 `Dialects` 注册即可同时被 CLI 与 Web 使用。

## License

MIT，见 [LICENSE](LICENSE)。
