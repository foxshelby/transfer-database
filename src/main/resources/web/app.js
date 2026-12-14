'use strict';

const $ = (id) => document.getElementById(id);
const state = { dialects: [], jobTimer: null, allTables: [], tableValues: {} };
const STORAGE_KEY = 'transferdb.settings.v1';

const opts = {
  includeDdl: 'includeDdl',
  includeData: 'includeData',
  dropIfExists: 'dropIfExists',
  includeIndexes: 'includeIndexes',
  includeForeignKeys: 'includeForeignKeys',
  includeComments: 'includeComments',
  includeAutoIncrement: 'includeAutoIncrement',
  createSchema: 'createSchema',
  ifNotExists: 'ifNotExists',
  transaction: 'transaction',
  disableForeignKeys: 'disableForeignKeys',
  verify: 'verify',
  upsert: 'upsert',
  perTable: 'perTable',
  gzip: 'gzip',
  batchSize: 'batchSize',
  maxRows: 'maxRows',
  commitEvery: 'commitEvery',
  schemaName: 'schemaName',
  outDir: 'outDir',
  outFile: 'outFile',
  globalWhere: 'globalWhere',
  globalLimit: 'globalLimit',
  globalOrder: 'globalOrder',
  skipMissing: 'skipMissing',
  compress: 'compress',
  tableFilter: 'tableFilter',
  excludeTables: 'excludeTables',
  encoding: 'encoding',
  geometryFormat: 'geometryFormat',
  allTables: 'allTables'
};

/** 逗号分隔的前缀/通配符 → 通配符列表；不带 * ? 的按前缀处理（自动补 *）。 */
function tablePatterns() {
  const raw = $('tableFilter').value.trim();
  if (!raw) {
    return [];
  }
  return raw.split(',').map((s) => s.trim()).filter((s) => s.length > 0)
    .map((p) => (/[*?]/.test(p) ? p : p + '*'));
}

function globToRegex(glob) {
  let regex = '';
  for (const ch of glob) {
    if (ch === '*') {
      regex += '.*';
    } else if (ch === '?') {
      regex += '.';
    } else {
      regex += ch.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
    }
  }
  return new RegExp('^' + regex + '$', 'i');
}

function matchesPatterns(name, patterns) {
  return patterns.some((p) => globToRegex(p).test(name));
}

function splitPatterns(value) {
  return value.split(',').map((s) => s.trim()).filter((s) => s.length > 0);
}

async function api(path, body) {
  const response = await fetch(path, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(body)
  });
  let data = null;
  try {
    data = await response.json();
  } catch (ignored) {
    data = {};
  }
  if (!response.ok) {
    throw new Error(data && data.error ? data.error : `请求失败 (HTTP ${response.status})`);
  }
  return data;
}

async function getJson(path) {
  const response = await fetch(path);
  const data = await response.json();
  if (!response.ok) {
    throw new Error(data && data.error ? data.error : `请求失败 (HTTP ${response.status})`);
  }
  return data;
}

function msg(element, text, kind) {
  element.textContent = text || '';
  element.className = 'msg' + (kind ? ' ' + kind : '');
}

function num(value) {
  return value === '' || value === null || value === undefined ? null : Number(value);
}

function formatElapsed(ms) {
  const total = Math.max(0, Math.floor(ms / 1000));
  const minutes = Math.floor(total / 60);
  const seconds = total % 60;
  return minutes > 0 ? `${minutes} 分 ${String(seconds).padStart(2, '0')} 秒` : `${seconds} 秒`;
}

function source() {
  const params = $('params').value.trim();
  const config = {
    host: $('host').value.trim() || '127.0.0.1',
    port: num($('port').value) || 3306,
    user: $('user').value.trim() || 'root',
    password: $('password').value,
    database: $('database').value.trim()
  };
  if (params) {
    config.params = params;
  }
  if ($('compress').checked) {
    config.compress = true;
  }
  return config;
}

function requireDatabase() {
  const database = $('database').value.trim();
  if (!database) {
    throw new Error('请填写源数据库名');
  }
  return database;
}

function buildDdl() {
  return {
    dropIfExists: $('dropIfExists').checked,
    createTable: $('includeDdl').checked,
    includeIndexes: $('includeIndexes').checked,
    includeForeignKeys: $('includeForeignKeys').checked,
    includeComments: $('includeComments').checked,
    includeAutoIncrement: $('includeAutoIncrement').checked,
    createSchema: $('createSchema').checked,
    schemaName: $('schemaName').value.trim(),
    ifNotExists: $('ifNotExists').checked
  };
}

function buildData() {
  const maxRows = num($('maxRows').value);
  const commitEvery = num($('commitEvery').value);
  return {
    batchSize: num($('batchSize').value) || 500,
    maxRowsPerTable: maxRows && maxRows > 0 ? maxRows : null,
    commitEvery: commitEvery && commitEvery > 0 ? commitEvery : 0,
    transaction: $('transaction').checked,
    upsert: $('upsert').checked,
    includeColumnList: true,
    disableForeignKeys: $('disableForeignKeys').checked,
    verify: $('verify').checked
  };
}

/** 全局条件：后端会把它合并进每一张表（WHERE 用 AND、LIMIT 取较小值）。 */
function buildFilter() {
  const filter = {};
  const where = $('globalWhere').value.trim();
  const orderBy = $('globalOrder').value.trim();
  const limit = num($('globalLimit').value);
  if (where) filter.where = where;
  if (orderBy) filter.orderBy = orderBy;
  if (limit && limit > 0) filter.limit = limit;
  if ($('skipMissing').checked) filter.skipMissingColumns = true;
  return filter;
}

function globalWhereText() {
  return $('globalWhere').value.trim();
}

/** 全局条件变化时，把「留空则继承全局」提示同步到每一行，避免用户误判条件是否生效。 */
function syncGlobalHints() {
  const global = globalWhereText();
  document.querySelectorAll('.table-row').forEach((row) => {
    row.querySelector('.where').placeholder =
      global ? `留空则继承全局: ${global}` : 'WHERE 条件，如 id > 100';
  });
}

function buildOutput(preview) {  return {
    file: $('outFile').value.trim() || null,
    directory: $('outDir').value.trim() || 'exports',
    perTable: $('perTable').checked,
    gzip: $('gzip').checked,
    preview: preview === true,
    previewLines: 400,
    encoding: $('encoding').value
  };
}

function collectTables() {
  const rows = Array.from(document.querySelectorAll('.table-row'));
  const tables = [];
  for (const row of rows) {
    if (!row.querySelector('.pick').checked) {
      continue;
    }
    const table = { name: row.dataset.name };
    const where = row.querySelector('.where').value.trim();
    const limit = num(row.querySelector('.limit').value);
    const orderBy = row.querySelector('.order').value.trim();
    if (where) table.where = where;
    if (limit && limit > 0) table.limit = limit;
    if (orderBy) table.orderBy = orderBy;
    tables.push(table);
  }
  return tables;
}

function buildRequest(preview) {
  requireDatabase();
  const includeDdl = $('includeDdl').checked;
  const includeData = $('includeData').checked;
  if (!includeDdl && !includeData) {
    throw new Error('请至少选择「DDL」或「数据」中的一项');
  }
  const allTables = $('allTables').checked;
  const tables = allTables ? [] : collectTables();
  if (!allTables && tables.length === 0) {
    throw new Error('请至少勾选一张表，或勾选「导出全部表」');
  }
  return {
    source: source(),
    dialect: $('dialect').value,
    tables,
    includeDdl,
    includeData,
    ddl: buildDdl(),
    data: buildData(),
    filter: buildFilter(),
    includeTables: tablePatterns(),
    excludeTables: splitPatterns($('excludeTables').value),
    geometryFormat: $('geometryFormat').value,
    output: buildOutput(preview)
  };
}

/** 结果卡片在长页面底部，吸底按钮条会挡住它；显式滚到视线内，否则用户以为点击没反应。 */
function reveal(element) {
  if (element && typeof element.scrollIntoView === 'function') {
    element.scrollIntoView({ behavior: 'smooth', block: 'center' });
  }
}

function setBusy(busy) {
  $('testBtn').disabled = busy;
  $('loadTablesBtn').disabled = busy;
  $('previewBtn').disabled = busy;
  $('exportBtn').disabled = busy;
}

function escapeHtml(text) {
  return String(text).replace(/[&<>"']/g, (ch) => ({
    '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;'
  }[ch]));
}

async function loadDialects() {
  try {
    const data = await getJson('/api/dialects');
    state.dialects = data.dialects;
    const select = $('dialect');
    select.innerHTML = '';
    for (const dialect of data.dialects) {
      const option = document.createElement('option');
      option.value = dialect.id;
      option.textContent = dialect.label;
      if (dialect.id === data.default) {
        option.selected = true;
      }
      select.appendChild(option);
    }
    updateDialectDesc();
  } catch (error) {
    msg($('connMsg'), '无法读取方言列表: ' + error.message, 'error');
  }
}

function updateDialectDesc() {
  const dialect = state.dialects.find((item) => item.id === $('dialect').value);
  $('dialectDesc').textContent = dialect ? dialect.description : '';
}

function renderTables(names) {
  state.allTables = names.slice();
  state.tableValues = {};
  renderFiltered();
}

/** 记住每行已填的勾选/WHERE/LIMIT/ORDER，重新渲染（筛选变化）后恢复，避免白填。 */
function snapshotRows() {
  document.querySelectorAll('.table-row').forEach((row) => {
    state.tableValues[row.dataset.name] = {
      picked: row.querySelector('.pick').checked,
      where: row.querySelector('.where').value,
      limit: row.querySelector('.limit').value,
      order: row.querySelector('.order').value
    };
  });
}

function renderFiltered() {
  snapshotRows();
  const container = $('tables');
  if (!state.allTables.length) {
    container.innerHTML = '<div class="empty">先连接数据库并点击「加载表」</div>';
    return;
  }
  const patterns = tablePatterns();
  const visible = patterns.length
    ? state.allTables.filter((name) => matchesPatterns(name, patterns))
    : state.allTables;

  container.innerHTML = '';
  if (!visible.length) {
    container.innerHTML = '<div class="empty">没有表名匹配当前筛选</div>';
  }
  const allChecked = $('allTables').checked;
  visible.forEach((name) => {
    const saved = state.tableValues[name] || {};
    const row = document.createElement('div');
    row.className = 'table-row';
    row.dataset.name = name;
    row.innerHTML = `
      <input type="checkbox" class="pick">
      <span class="name" title="${escapeHtml(name)}">${escapeHtml(name)}</span>
      <input class="where" placeholder="WHERE 条件，如 id > 100">
      <input class="limit" type="number" min="1" placeholder="LIMIT">
      <input class="order" placeholder="ORDER BY，如 id DESC">`;
    row.querySelector('.pick').checked = saved.picked === undefined ? true : saved.picked;
    row.querySelector('.where').value = saved.where || '';
    row.querySelector('.limit').value = saved.limit || '';
    row.querySelector('.order').value = saved.order || '';
    row.querySelector('.where').disabled = allChecked;
    row.querySelector('.limit').disabled = allChecked;
    row.querySelector('.order').disabled = allChecked;
    if (allChecked) {
      row.classList.add('disabled');
    }
    container.appendChild(row);
  });
  syncGlobalHints();
  if (patterns.length) {
    msg($('tableMsg'), `匹配 ${visible.length} / ${state.allTables.length} 张表`, 'ok');
  }
}

async function testConnection() {
  msg($('connMsg'), '正在连接...');
  try {
    requireDatabase();
    const data = await api('/api/test', source());
    msg($('connMsg'), `连接成功 · MySQL ${data.version}`, 'ok');
    const list = $('databaseList');
    list.innerHTML = '';
    (data.databases || []).forEach((name) => {
      const option = document.createElement('option');
      option.value = name;
      list.appendChild(option);
    });
  } catch (error) {
    msg($('connMsg'), error.message, 'error');
  }
}

async function loadTables() {
  try {
    requireDatabase();
    msg($('tableMsg'), '正在读取表...');
    const data = await api('/api/tables', { source: source() });
    const names = (data.tables || []).map((item) => item.name);
    msg($('tableMsg'), `共 ${names.length} 张表`, 'ok');
    renderTables(names);
  } catch (error) {
    msg($('tableMsg'), error.message, 'error');
  }
}

async function previewSql() {
  let request;
  try {
    request = buildRequest(true);
  } catch (error) {
    msg($('exportMsg'), error.message, 'error');
    return;
  }
  $('previewCard').hidden = false;
  $('preview').textContent = '正在生成预览...';
  $('previewMeta').textContent = '';
  msg($('exportMsg'), '正在生成预览…');
  reveal($('previewCard'));
  setBusy(true);
  try {
    const result = await api('/api/export', request);
    $('preview').textContent = result.previewText;
    $('previewMeta').textContent =
      `${result.tables} 张表 · ${result.rows} 行 · ${result.statements} 条语句` +
      (result.truncated ? ' · 预览已截断' : '');
    msg($('exportMsg'), '预览已生成，见下方「SQL 预览」', 'ok');
  } catch (error) {
    $('preview').textContent = '';
    msg($('exportMsg'), error.message, 'error');
  } finally {
    setBusy(false);
  }
}

async function startExport() {
  let request;
  try {
    request = buildRequest(false);
  } catch (error) {
    msg($('exportMsg'), error.message, 'error');
    return;
  }
  setBusy(true);
  msg($('exportMsg'), '正在启动导出任务...');
  $('jobCard').hidden = false;
  $('downloadLink').hidden = true;
  $('bar').style.width = '0%';
  $('jobCard').querySelector('.progress').classList.add('indeterminate');
  msg($('jobMsg'), '任务已提交，等待执行...');
  reveal($('jobCard'));
  try {
    const data = await api('/api/export', request);
    msg($('exportMsg'), '任务已提交，正在导出…');
    pollJob(data.jobId);
  } catch (error) {
    setBusy(false);
    msg($('exportMsg'), error.message, 'error');
    msg($('jobMsg'), error.message, 'error');
  }
}

function pollJob(jobId) {
  clearTimeout(state.jobTimer);
  const tick = async () => {
    try {
      const job = await getJson(`/api/jobs/${jobId}`);
      const elapsed = job.startedAt ? formatElapsed(Date.now() - job.startedAt) : '';
      $('jobState').textContent = job.state === 'DONE' ? '完成'
        : job.state === 'ERROR' ? '失败'
          : `运行中 · 已运行 ${elapsed}`;
      const progress = $('jobCard').querySelector('.progress');
      if (job.state === 'RUNNING') {
        progress.classList.add('indeterminate');
        if (job.dataTotal > 0) {
          // 正在导数据：显示当前表 + 表进度 + 已运行时长，大表扫描期间也会走秒
          msg($('jobMsg'), `正在导出 ${job.table || ''}（第 ${job.dataDone}/${job.dataTotal} 张表）` +
            ` · 本表已写 ${job.rows} 行 · 已运行 ${elapsed}`);
        } else if (job.tablesTotal > 0 && !job.rows) {
          msg($('jobMsg'), `正在读取表结构 ${job.tablesDone}/${job.tablesTotal} · 已运行 ${elapsed}`);
        } else {
          msg($('jobMsg'), `正在导出 ${job.table || ''} · 已写 ${job.rows} 行 · ${job.statements} 条语句 · 已运行 ${elapsed}`);
        }
      } else {
        progress.classList.remove('indeterminate');
        $('bar').style.width = '100%';
      }
      if (job.state === 'DONE') {
        const result = job.result || {};
        let extra = '';
        if (result.validations && result.validations.length) {
          const matched = result.validations.filter((v) => v.matched && !v.error).length;
          extra += ` · 校验 ${matched}/${result.validations.length} 表行数一致`;
          if (result.mismatchedTables > 0) {
            extra += '（有差异）';
          }
        }
        if (result.sha256) {
          extra += ` · SHA-256 ${result.sha256.slice(0, 12)}…`;
        }
        if (result.excludedTables && result.excludedTables.length) {
          extra += ` · 按名称排除 ${result.excludedTables.length} 张表`;
        }
        if (result.skippedTables && result.skippedTables.length) {
          const names = result.skippedTables.slice(0, 5).join(', ');
          extra += ` · 跳过 ${result.skippedTables.length} 张表（缺列）: ${names}` +
            (result.skippedTables.length > 5 ? ' …' : '');
        }
        msg($('jobMsg'),
          `完成：${result.tables} 张表 · ${result.rows} 行 · ${result.statements} 条语句 · ` +
          `${(result.bytes / 1024).toFixed(1)} KB · ${result.durationMs} ms${extra}`, 'ok');
        msg($('exportMsg'), `导出完成 · ${(result.bytes / 1024).toFixed(1)} KB，见下方「导出进度」`, 'ok');
        $('downloadLink').href = `/api/jobs/${jobId}/download`;
        $('downloadLink').hidden = false;
        reveal($('jobCard'));
        setBusy(false);
        return;
      }
      if (job.state === 'ERROR') {
        msg($('jobMsg'), job.error || '导出失败', 'error');
        msg($('exportMsg'), '导出失败，原因见下方「导出进度」', 'error');
        reveal($('jobCard'));
        setBusy(false);
        return;
      }
      state.jobTimer = setTimeout(tick, 900);
    } catch (error) {
      msg($('jobMsg'), error.message, 'error');
      setBusy(false);
    }
  };
  tick();
}

function saveSettings() {
  try {
    const data = {
      conn: {
        host: $('host').value, port: $('port').value, user: $('user').value,
        database: $('database').value, params: $('params').value
      },
      dialect: $('dialect').value,
      options: {}
    };
    Object.entries(opts).forEach(([key, id]) => {
      const element = $(id);
      data.options[key] = element.type === 'checkbox' ? element.checked : element.value;
    });
    localStorage.setItem(STORAGE_KEY, JSON.stringify(data));
  } catch (ignored) {
    // localStorage 不可用时静默忽略
  }
}

function restoreSettings() {
  let data = null;
  try {
    data = JSON.parse(localStorage.getItem(STORAGE_KEY) || 'null');
  } catch (ignored) {
    return;
  }
  if (!data) {
    return;
  }
  if (data.conn) {
    ['host', 'port', 'user', 'database', 'params'].forEach((key) => {
      if (data.conn[key] !== undefined && $(key)) {
        $(key).value = data.conn[key];
      }
    });
  }
  if (data.dialect) {
    $('dialect').value = data.dialect;
  }
  if (data.options) {
    Object.entries(opts).forEach(([key, id]) => {
      const element = $(id);
      if (data.options[key] === undefined) {
        return;
      }
      if (element.type === 'checkbox') {
        element.checked = !!data.options[key];
      } else {
        element.value = data.options[key];
      }
    });
  }
}

function bind() {
  $('testBtn').addEventListener('click', testConnection);
  $('loadTablesBtn').addEventListener('click', loadTables);
  $('previewBtn').addEventListener('click', previewSql);
  $('exportBtn').addEventListener('click', startExport);
  $('dialect').addEventListener('change', updateDialectDesc);
  $('globalWhere').addEventListener('input', syncGlobalHints);
  $('tableFilter').addEventListener('input', renderFiltered);
  $('allTables').addEventListener('change', () => {
    const all = $('allTables').checked;
    document.querySelectorAll('.table-row').forEach((row) => {
      row.classList.toggle('disabled', all);
      row.querySelector('.where').disabled = all;
      row.querySelector('.limit').disabled = all;
      row.querySelector('.order').disabled = all;
    });
  });
  document.querySelectorAll('input, select').forEach((element) => {
    element.addEventListener('change', saveSettings);
  });
  $('serverState').textContent = '本地服务 · ' + location.host;
}

(async function boot() {
  restoreSettings();
  bind();
  await loadDialects();
  updateDialectDesc();
})();
