# TransferDB → 达梦 DM8 真机验证报告

日期：2026-12-13　环境：Windows / JDK 21 / TransferDB 1.0.0（`target/transfer-database.jar`）
源库：MySQL 8.4（本地临时实例 127.0.0.1:3307，库 `demo` 4 表 11 行、库 `demo2.edge` 边界数据）
目标库：DM8（docker 镜像 `dm8_single:dm8_20241022_rev244896_x86_rh6_64`，127.0.0.1:5236，SYSDBA/SYSDBA001，`CASE_SENSITIVE=1`、`LENGTH_IN_CHAR=0`）

## 一、结论（修复后）

**开箱即用。** `export --target dm --fks --drop` 生成的脚本交给 disql 执行：

```
24 条语句 executed successfully，4 条多行 INSERT 各 affect rows，
0 条错误，数据与源库逐字段一致，主键/外键/identity/注释/索引全部建立。
```

同一脚本可重复执行（幂等），无残留报错中断。

## 二、本次修复的 6 个缺陷

| # | 缺陷 | 修改 | 验证 |
|---|---|---|---|
| 1 | 不生成 `CREATE SCHEMA`，`"demo"` schema 不存在 | `src/main/java/io/github/foxshelby/transferdb/dialect/DmDialect.java:207-212` 输出 `CREATE SCHEMA "demo";` + 单独一行 `/` | DDL 成功，不再 `Invalid schema name [demo]` |
| 2 | 自增列显式插入缺 `SET IDENTITY_INSERT` | `DmDialect.java:221-234` 支持 `SET IDENTITY_INSERT "s"."t" ON/OFF;` | orders/users 原值 1/2/3 落库，无 `[-2723]` |
| 3 | `--fks` 外键 ALTER 在 INSERT 之前 | `src/main/java/io/github/foxshelby/transferdb/export/ExportService.java`：`writeDdl` 只返回外键，`writeSingleFile`/`writePreview`/`writePerTable` 在数据之后输出 | 2 个外键约束建立，无 `[-6607]` |
| 4 | `--schema` 污染源端查询 | `ExportService.java:96` 改为 `source.openRows(meta, req.source.database, ...)`，`validate` 同改 | `--database demo --schema dm_target` 导出成功，目标表在 `"dm_target"` |
| 5 | `YEAR` 列 `NUMBER(4)` 但字面量是 `'2024-01-01'` | `src/main/java/io/github/foxshelby/transferdb/source/RowIterator.java` 把 `year` 按 `rs.getInt` 取整 | `demo2.edge.yr` 写入 `2024`，无 `[-6111]` |
| 6 | `--drop` 的 `DROP TABLE` 无 `IF EXISTS` | `DmDialect.java:214-219` 恒输出 `DROP TABLE IF EXISTS` | 空库首跑不报 `[-2106]`，重跑正常 |
| 7 | `--per-table` 按字母序输出文件，父表可能排在后、外键又落在不确定位置 | `ExportService.java` 新增 `dependencyOrder`：按外键依赖排序并用 `01-`/`02-` 前缀命名，外键统一放最后一个文件的数据之后 | 4 个文件按 01→04 顺序执行全部成功，数据与外键正确 |

DM 语法实测要点：`CREATE SCHEMA` 是块语句，disql 必须看到 `/` 才认为完成，否则整份脚本报
`The script file is not complete,last sql has not been executed.`；`IF NOT EXISTS`、`AUTHORIZATION SYSDBA` 等变体同样无法省略 `/`。因此脚本需用 disql 或 DM 管理工具执行。

## 三、验证结果

### 3.1 主库 `demo`（4 表 11 行）

| 项目 | 结果 |
|---|---|
| 行数 | `users=3, orders=3, order_items=3, logs=2` |
| 约束 | 3 个 `P` 主键 + `fk_orders_user`、`fk_items_order` 两个 `R` 外键 |
| identity | 显式插入后仍为 1/2/3 |
| 中文 / `O'Reilly` / emoji | `张三`、`O'Reilly 的订单`、`😀🚀`（`demo2.edge`）原样 |
| BLOB / JSON / BIT | `HEXTORAW('DEADBEEF')`、`{"ok": true}`、`flags=5` 正确 |
| TIME / DATETIME(3) | `10:00:00`、`03:04:05.678` 精度保留 |
| 索引 / 注释 | `dba_indexes` 12 个、列注释 3 条 |
| 幂等重跑 | 同脚本再次执行：24 条成功、4 条 affect rows，数据仍 3/3/3/2 |

### 3.2 边界表 `demo2.edge`

`empty_str`（空串）、`blank`（纯空格）、`tm`（23:59:59）、`yr`（YEAR→2024）、`dec1`（12.3456）、`bit1`、`emoji`、4500 字长文本、`dt3` 毫秒、保留字列 `select`/`order`、全 NULL 行——全部写入成功，逐字段核对一致。

### 3.3 其他方言回归

`--target postgres/oracle/sqlserver/mysql/sqlite/kingbase --fks` 全部生成正常，外键语句位于数据之后（SQLite 为建表内联外键，符合预期）。SQL Server 的 `SET IDENTITY_INSERT`、Oracle 的 `NUMBER(19)` 等原有行为未受影响。

### 3.4 单元测试

`mvn -q test`：26 个测试通过（0 失败，SQL Server 回灌测试在无实例时自动跳过）。新增 3 个 DM 断言：`createSchema` 带 `/`、`IDENTITY_INSERT` 开关、`DROP TABLE IF EXISTS`。

### 3.5 分文件导出（`--per-table`）

输出 `01-logs.sql`、`02-users.sql`、`03-orders.sql`、`04-order_items.sql`，按文件名顺序依次执行：4 个文件全部 `executed successfully`，外键两条在 `04-order_items.sql` 末尾建立，`users=3, orders=3, order_items=3, logs=2`。

## 四、遗留限制（非阻断）

- `VARCHAR(n)` 按字节计：源库接近列宽上限的中文/emoji 文本可能 `Column ... out of length`；目标实例建库时设 `LENGTH_IN_CHAR=1` 可避免。
- MySQL 的 `DEFAULT ''` 不会出现在 DM DDL（DM 中 `''` 等价 NULL），数据本身正常插入。
- `SET IDENTITY_INSERT` 显式插入会推进 identity 计数器，需要「原样重置」时先 `TRUNCATE` 或调整 `INCREMENT`。
- 生成脚本的 `CREATE SCHEMA` 带 `/` 结束符，非 disql 的 JDBC 执行器需自行识别。

## 五、复现步骤

```powershell
# 目标库
docker run -d --name transferdb-dm -p 5236:5236 -e SYSDBA_PASSWD=SYSDBA001 -e CHG_PASSWD=dameng777 dm8_single:dm8_20241022_rev244896_x86_rh6_64
# 导出
java -Dfile.encoding=UTF-8 -jar target/transfer-database.jar export --host 127.0.0.1 --port 3307 `
  --user root --database demo --target dm --fks --drop --out exports/demo-dm.sql
# 执行（容器内 disql，脚本需以 /tmp 挂载或 docker cp 进去）
docker cp exports/demo-dm.sql transferdb-dm:/tmp/demo-dm.sql
docker exec transferdb-dm bash /tmp/run.sh /tmp/demo-dm.sql
```

产物：`exports/demo-dm-fixed.sql`（主库）、`exports/edge-dm.sql`（边界表）、`exports/demo-dm-target.sql`（`--schema` 解耦验证）。

## 六、附：修复前的失败记录（历史）

修复前同一脚本按默认方式执行，DDL 之外第一条 INSERT 即失败：

```
[-2103]:Error in line: 10  Invalid schema name [demo].
```

随后依次暴露：`[-2723]` 需要 `SET IDENTITY_INSERT`；`[-6607]` 外键先于数据；`--schema` 触发 `Table 'demo.edge' doesn't exist`；`YEAR` 列 `[-6111]`；`--drop` 触发 `[-2106]`。
手工改 5 处后数据可落库（`users=3, orders=3, order_items=3, logs=2`，2 个外键），这些改动现已全部固化进代码。
