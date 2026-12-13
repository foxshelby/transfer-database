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

要求：JDK 17+（无需本机安装 Maven，仓库自带 `mvnw`）。

```bash
./mvnw -q -DskipTests package
java -jar target/transfer-database.jar --help
```

> `mvnw` 会把依赖下载到仓库内的 `.m2repo/`，不写用户目录。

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

## Web 界面

```bash
java -jar target/transfer-database.jar web --port 8080
# 打开 http://127.0.0.1:8080
```

1. 填写主机、端口、用户、密码、数据库，点击「测试连接」；成功后会自动列出数据库。
2. 选择目标方言与选项，点击「加载表」。
3. 勾选表，填写 WHERE / LIMIT / ORDER BY，选择 DDL/数据。
4. 「预览 SQL」确认结果，或「导出」后台生成后下载。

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
| `dm` | 达梦 DM8 | `NUMBER/VARCHAR/CLOB/BLOB`、`IDENTITY(1,1)`、`COMMENT ON` |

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
| `BIGINT UNSIGNED`（自增） | `bigint` + IDENTITY | `NUMBER(20)` + IDENTITY | `numeric(20)` + IDENTITY | `INTEGER` + AUTOINCREMENT |
| `TINYINT(1)` | `boolean` | `NUMBER(3)` | `smallint` | `INTEGER` |
| `ENUM/SET` | `varchar(n)` | `VARCHAR2(n CHAR)` | `nvarchar(n)` | `TEXT` |
| `JSON` | `jsonb` | `CLOB` | `nvarchar(max)` | `TEXT` |
| `BLOB` | `bytea` | `BLOB` | `varbinary(max)` | `BLOB` |
| `BIT(8)` | `bit(8)` | `NUMBER(20)` | `varbinary(1)` | `INTEGER` |
| `DATETIME` | `timestamp` | `TIMESTAMP` | `datetime2(7)` | `TEXT` |

## 实测验证

- `./mvnw test`：23 个测试全部通过（含可选的真实 SQL Server 回灌测试；未设置 `TRANSFERDB_SQLSERVER_URL` 时该测试自动跳过，其余 22 个通过）。
- **SQLite**：导出的脚本用 sqlite3 执行后，中文、换行、`O'Reilly`、BLOB、JSON、BIT、ENUM、日期时间与源库一致。
- **PostgreSQL 16**：把 `exports/demo-postgresql.sql` 直接执行到真实 PG 16，3 张表数据、注释、索引、`jsonb`、`bytea`、`bit(8)` 全部正确。
- **MySQL 8.4**：导出脚本导入全新的 MySQL 8.4 实例，数据逐字段一致。
- **SQL Server（Azure SQL Edge 15，T-SQL 兼容）**：DDL+数据真实执行通过，中文、JSON、VARBINARY、BIT、IDENTITY 与源库一致；`--upsert` 生成的 `MERGE` 二次执行后行数不变、被改字段正确更新。复现方式：
  ```bash
  docker run -d --name transferdb-mssql -e ACCEPT_EULA=Y \
    -e MSSQL_SA_PASSWORD='Str0ng!Passw0rd' -p 14333:1433 mcr.microsoft.com/azure-sql-edge:latest
  TRANSFERDB_SQLSERVER_URL='jdbc:sqlserver://127.0.0.1:14333;encrypt=false;trustServerCertificate=true' \
    ./mvnw -Dtest=SqlServerRoundTripTest test
  ```
- Oracle / 达梦语法按各自方言生成；MERGE 语句经 sqlglot 30.40 按 oracle 方言逐条解析通过。Oracle XE 21c 镜像只有 amd64 版，在 arm64 Docker 上启动报 `ORA-12547: TNS:lost contact`（模拟器兼容问题），达梦无公共镜像，因此这两者未做真实执行，建议上线前在目标库空库试跑。
- 行数校验只比行数，不比对字段内容；需要逐字节校验时请核对输出的 SHA-256。

> 中文乱码提示：用 `mysql` 客户端导入 SQL 文件时加 `--default-character-set=utf8mb4`，否则可能被按 latin1 解释造成二次编码。

## 限制与注意事项

- 目标库/schema 需提前存在（默认会生成 `CREATE SCHEMA/TABLE`，但 Oracle 的 schema 通常等同于用户，需先建用户）。可用 `--no-create-schema` 关闭建 schema。
- 无符号 `BIGINT` 在 PostgreSQL 中若为自增列会退化为 `bigint`（identity 不支持 numeric）；超过 2^63-1 的值请改用 `numeric(20)` 并自行处理。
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
