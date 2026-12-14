const { app, BrowserWindow, ipcMain, shell } = require('electron');
const path = require('path'), fs = require('fs'), os = require('os');
const { Client, Authenticator } = require('minecraft-launcher-core');

const VERSIONS = ['1.21.11']; // мод собран под 1.21.11
const ROOT = process.platform === 'win32' ? path.join(process.env.APPDATA, '.minecraft')
  : process.platform === 'darwin' ? path.join(os.homedir(), 'Library/Application Support/minecraft')
  : path.join(os.homedir(), '.minecraft');
const MOD_DIR = app.isPackaged ? path.join(process.resourcesPath, 'mod') : path.join(__dirname, 'mod');
const instDir = v => path.join(ROOT, 'aimassist-instances', v);
let win;

const settingsFile = () => path.join(app.getPath('userData'), 'settings.json');
const loadSettings = () => { try { return JSON.parse(fs.readFileSync(settingsFile())); } catch { return { nick: '', version: '1.21.11', ram: 4 }; } };
const log = m => win && win.webContents.send('log', String(m));

const crypto = require('crypto');
const sleep = ms => new Promise(r => setTimeout(r, ms));
/** fetch с таймаутом и тремя попытками — сеть может моргать. */
async function fetchRetry(url, tries = 3) {
  let last;
  for (let i = 1; i <= tries; i++) {
    const ac = new AbortController(), t = setTimeout(() => ac.abort(), 120000);
    try {
      const r = await fetch(url, { headers: { 'User-Agent': 'Espada/1.0' }, signal: ac.signal });
      if (r.ok) return r;
      last = new Error(`${url} → HTTP ${r.status}`);
      if (r.status < 500 && r.status !== 429) break; // повторять смысла нет
    } catch (e) { last = e.name === 'AbortError' ? new Error('Таймаут: ' + url) : e; }
    finally { clearTimeout(t); }
    if (i < tries) { log(`Повтор загрузки (${i}/${tries - 1})…`); await sleep(1500 * i); }
  }
  throw new Error('Нет связи с интернетом или сервер недоступен: ' + (last && last.message || last));
}
async function getJson(url) { return (await fetchRetry(url)).json(); }
/** Скачивает во временный файл, проверяет хэш (если известен) и только потом кладёт на место. */
async function download(url, dest, hash) {
  const r = await fetchRetry(url);
  const buf = Buffer.from(await r.arrayBuffer());
  if (hash && hash.value && crypto.createHash(hash.algo).update(buf).digest('hex').toLowerCase() !== String(hash.value).toLowerCase())
    throw new Error('Файл скачался повреждённым (не совпал хэш): ' + path.basename(dest));
  fs.mkdirSync(path.dirname(dest), { recursive: true });
  const part = dest + '.part';
  fs.writeFileSync(part, buf);
  fs.renameSync(part, dest);
}
async function prepareFabric(mc) {
  // уже установленный Fabric работает и без интернета
  const vdir = path.join(ROOT, 'versions');
  try {
    const have = fs.readdirSync(vdir).filter(n => n.startsWith('fabric-loader-') && n.endsWith('-' + mc)
      && fs.existsSync(path.join(vdir, n, n + '.json'))).sort().pop();
    if (have) return have;
  } catch {}
  const list = await getJson(`https://meta.fabricmc.net/v2/versions/loader/${mc}`);
  if (!list.length) throw new Error('Fabric не поддерживает ' + mc);
  const l = (list.find(x => x.loader.stable) || list[0]).loader.version;
  const id = `fabric-loader-${l}-${mc}`;
  const file = path.join(vdir, id, id + '.json');
  log('Скачиваю Fabric ' + l);
  const prof = await getJson(`https://meta.fabricmc.net/v2/versions/loader/${mc}/${l}/profile/json`);
  fs.mkdirSync(path.dirname(file), { recursive: true });
  fs.writeFileSync(file, JSON.stringify(prof));
  return id;
}
async function prepareMods(mc) {
  const mods = path.join(instDir(mc), 'mods');
  fs.mkdirSync(mods, { recursive: true });
  // недокачанные файлы прошлых запусков
  for (const f of fs.readdirSync(mods)) if (f.endsWith('.part')) fs.rmSync(path.join(mods, f), { force: true });
  if (!fs.readdirSync(mods).some(f => f.startsWith('fabric-api') && f.endsWith('.jar'))) {
    log('Скачиваю Fabric API');
    const q = `https://api.modrinth.com/v2/project/fabric-api/version?game_versions=${encodeURIComponent(JSON.stringify([mc]))}&loaders=${encodeURIComponent('["fabric"]')}`;
    const vs = await getJson(q);
    if (!vs.length) throw new Error('Fabric API для ' + mc + ' не найден');
    const v = vs.find(x => x.version_type === 'release') || vs[0];
    const f = v.files.find(x => x.primary) || v.files[0];
    const hash = f.hashes && f.hashes.sha512 ? { algo: 'sha512', value: f.hashes.sha512 } : f.hashes && f.hashes.sha1 ? { algo: 'sha1', value: f.hashes.sha1 } : null;
    await download(f.url, path.join(mods, f.filename), hash);
  }
  const src = [`aimassist-${mc}.jar`, 'aimassist.jar'].map(n => path.join(MOD_DIR, n)).find(fs.existsSync);
  if (!src) { log('⚠ Мод не найден в папке mod/ — игра запустится без него'); return; }
  fs.copyFileSync(src, path.join(mods, 'aimassist.jar'));
  log('Мод установлен');
}


// ---------- моды производительности (Modrinth) ----------
const PERF = [['sodium', 'Sodium', 'pf_sodium'], ['lithium', 'Lithium', 'pf_lithium'], ['ferrite-core', 'FerriteCore', 'pf_ferrite'],
  ['immediatelyfast', 'ImmediatelyFast', 'pf_ifast'], ['entityculling', 'Entity Culling', 'pf_cull']];
/** Ставит включённые и убирает выключенные моды. Нет версии под игру или нет сети — пропускаем мод, игра всё равно запустится. */
async function preparePerf(mc, ui) {
  const mods = path.join(instDir(mc), 'mods'), regFile = path.join(mods, '.espada-perf.json');
  let reg = {};
  try { reg = JSON.parse(fs.readFileSync(regFile, 'utf8')); } catch {}
  for (const [slug, name, id] of PERF) {
    const on = ui[id] !== false, have = reg[slug] && fs.existsSync(path.join(mods, reg[slug]));
    if (!on) { if (reg[slug]) { fs.rmSync(path.join(mods, reg[slug]), { force: true }); delete reg[slug]; } continue; }
    if (have) continue;
    try {
      const q = `https://api.modrinth.com/v2/project/${slug}/version?game_versions=${encodeURIComponent(JSON.stringify([mc]))}&loaders=${encodeURIComponent('["fabric"]')}`;
      const vs = await getJson(q);
      if (!vs.length) { log(`⚠ ${name}: нет версии для ${mc} — пропускаю`); continue; }
      const v = vs.find(x => x.version_type === 'release') || vs[0];
      const f = v.files.find(x => x.primary) || v.files[0];
      const hash = f.hashes && f.hashes.sha512 ? { algo: 'sha512', value: f.hashes.sha512 } : f.hashes && f.hashes.sha1 ? { algo: 'sha1', value: f.hashes.sha1 } : null;
      log(`Скачиваю ${name} ${v.version_number}`);
      await download(f.url, path.join(mods, f.filename), hash);
      reg[slug] = f.filename;
    } catch (e) { log(`⚠ ${name}: ${e.message} — пропускаю`); }
  }
  try { fs.writeFileSync(regFile, JSON.stringify(reg)); } catch {}
}

const { execFileSync } = require('child_process');
const RUNTIME = path.join(ROOT, 'espada-runtime');
const JAVA_DIR = path.join(RUNTIME, 'java21');
const javaBin = () => path.join(JAVA_DIR, 'bin', process.platform === 'win32' ? 'javaw.exe' : 'java');
function systemJavaOk() {
  try {
    const r = require('child_process').spawnSync('java', ['-version'], { encoding: 'utf8' });
    return /version "(2[1-9]|[3-9]\d)/.test((r.stderr || '') + (r.stdout || ''));
  } catch { return false; }
}
async function prepareJava() {
  if (fs.existsSync(javaBin())) return javaBin();
  if (systemJavaOk()) return 'java';
  log('Скачиваю Java 21 (один раз, ~50 МБ)…');
  const os_ = process.platform === 'win32' ? 'windows' : process.platform === 'darwin' ? 'mac' : 'linux';
  const arch = process.arch === 'arm64' ? 'aarch64' : 'x64';
  let url = `https://api.adoptium.net/v3/binary/latest/21/ga/${os_}/${arch}/jre/hotspot/normal/eclipse`, hash = null;
  try { // адрес и контрольная сумма из каталога Adoptium
    const a = await getJson(`https://api.adoptium.net/v3/assets/latest/21/hotspot?architecture=${arch}&image_type=jre&os=${os_}&vendor=eclipse`);
    const pk = a[0] && a[0].binary && a[0].binary.package;
    if (pk && pk.link) { url = pk.link; if (pk.checksum) hash = { algo: 'sha256', value: pk.checksum }; }
  } catch {}
  const ext = process.platform === 'win32' ? '.zip' : '.tar.gz';
  fs.mkdirSync(RUNTIME, { recursive: true });
  const tmp = path.join(RUNTIME, 'java21' + ext);
  await download(url, tmp, hash);
  log('Распаковываю Java…');
  const tmpOut = path.join(RUNTIME, 'java21-tmp');
  fs.rmSync(tmpOut, { recursive: true, force: true });
  fs.mkdirSync(tmpOut, { recursive: true });
  // в Windows берём системный tar (bsdtar): tar из Git умеет только tar-архивы и не прочитает zip
  const sysTar = process.platform === 'win32' ? path.join(process.env.SystemRoot || 'C:\\Windows', 'System32', 'tar.exe') : 'tar';
  execFileSync(fs.existsSync(sysTar) ? sysTar : 'tar', ['-xf', tmp, '-C', tmpOut]);
  const inner = fs.readdirSync(tmpOut)[0];
  let home = path.join(tmpOut, inner);
  if (process.platform === 'darwin') home = path.join(home, 'Contents', 'Home');
  fs.rmSync(JAVA_DIR, { recursive: true, force: true });
  fs.renameSync(home, JAVA_DIR);
  fs.rmSync(tmpOut, { recursive: true, force: true });
  fs.rmSync(tmp, { force: true });
  return javaBin();
}

const saveSettings = patch => fs.writeFileSync(settingsFile(), JSON.stringify({ ...loadSettings(), ...patch }));
ipcMain.handle('win', (_, a) => { if (!win) return; if (a === 'min') win.minimize(); else if (a === 'close') win.close(); });
ipcMain.handle('init', () => { const st = loadSettings(); if (!VERSIONS.includes(st.version)) st.version = VERSIONS[0]; return { versions: VERSIONS, settings: st, platform: process.platform, totalGb: Math.floor(os.totalmem() / 2 ** 30) }; });
ipcMain.handle('save', (_, s) => saveSettings(s));
const clampInt = (v, lo, hi) => { v = parseInt(v, 10); return Number.isFinite(v) ? Math.min(hi, Math.max(lo, v)) : null; };

function makeShortcut() {
  const desktop = app.getPath('desktop');
  if (process.platform === 'win32') {
    return shell.writeShortcutLink(path.join(desktop, 'Espada.lnk'), 'create', {
      target: process.execPath,
      args: app.isPackaged ? '' : `"${app.getAppPath()}"`,
      cwd: app.isPackaged ? path.dirname(process.execPath) : app.getAppPath(),
      icon: app.isPackaged ? process.execPath : path.join(__dirname, 'icon.ico'), iconIndex: 0, description: 'Espada'
    });
  }
  if (process.platform === 'linux') {
    const f = path.join(desktop, 'espada.desktop');
    fs.writeFileSync(f, `[Desktop Entry]\nType=Application\nName=Espada\nExec="${process.execPath}" "${app.getAppPath()}"\nIcon=${path.join(__dirname, 'icon.png')}\nTerminal=false\n`);
    fs.chmodSync(f, 0o755);
    return true;
  }
  return false;
}
ipcMain.handle('shortcut', (_, add) => {
  saveSettings({ shortcutAsked: true });
  if (!add) return false;
  try { return makeShortcut(); } catch (e) { log('Ярлык: ' + e.message); return false; }
});
const writeCfg = (version, cfg) => {
  const f = path.join(instDir(version), 'config', 'aimassist-settings.json');
  fs.mkdirSync(path.dirname(f), { recursive: true });
  // белый список серверов хранится только в игре — не затираем его
  try { const old = JSON.parse(fs.readFileSync(f, 'utf8')); if (Array.isArray(old.allowedServers)) cfg = { ...cfg, allowedServers: old.allowedServers }; } catch {}
  fs.writeFileSync(f, JSON.stringify(cfg, null, 2));
};
ipcMain.handle('botcfg', (_, { version, cfg }) => { writeCfg(version, cfg); return true; });


// ---------- ресурспаки ----------
const packsDir = () => path.join(app.getPath('userData'), 'packs');
const packList = () => { try { return fs.readdirSync(packsDir()).filter(f => /\.zip$/i.test(f)); } catch { return []; } };
function editPackList(gd, fn) {
  const opt = path.join(gd, 'options.txt');
  const lines = fs.existsSync(opt) ? fs.readFileSync(opt, 'utf8').split(/\r?\n/).filter(l => l !== '') : [];
  const i = lines.findIndex(l => l.startsWith('resourcePacks:'));
  let arr = ['vanilla'];
  if (i >= 0) { try { arr = JSON.parse(lines[i].slice('resourcePacks:'.length)); } catch {} }
  const line = 'resourcePacks:' + JSON.stringify(fn(arr));
  if (i >= 0) lines[i] = line; else lines.push(line);
  fs.mkdirSync(gd, { recursive: true });
  fs.writeFileSync(opt, lines.join('\n') + '\n');
}
/** Копирует включённые в лаунчере паки в папку игры и прописывает их в options.txt (скин потом ставится сверху). */
function preparePacks(mc) {
  const gd = instDir(mc), all = packList();
  const on = (loadSettings().packsOn || []).filter(n => all.includes(n));
  const rp = path.join(gd, 'resourcepacks');
  fs.mkdirSync(rp, { recursive: true });
  for (const n of all) {
    const src = path.join(packsDir(), n), dst = path.join(rp, n);
    if (!on.includes(n)) { fs.rmSync(dst, { force: true }); continue; }
    if (!fs.existsSync(dst) || fs.statSync(dst).size !== fs.statSync(src).size) fs.copyFileSync(src, dst);
  }
  editPackList(gd, arr => arr.filter(x => !all.some(n => x === 'file/' + n)).concat(on.map(n => 'file/' + n)));
  return on.length;
}
ipcMain.handle('packsList', () => {
  const on = loadSettings().packsOn || [];
  return packList().map(n => ({ name: n, size: fs.statSync(path.join(packsDir(), n)).size, on: on.includes(n) }));
});
ipcMain.handle('packAdd', (_, p) => {
  try {
    const name = path.basename(String(p));
    if (!/\.zip$/i.test(name)) return { ok: false };
    const fd = fs.openSync(p, 'r'), b = Buffer.alloc(2);
    fs.readSync(fd, b, 0, 2, 0); fs.closeSync(fd);
    if (b.toString('latin1') !== 'PK') return { ok: false };
    fs.mkdirSync(packsDir(), { recursive: true });
    fs.copyFileSync(p, path.join(packsDir(), name));
    return { ok: true, name };
  } catch (e) { log('Ресурспак: ' + e.message); return { ok: false }; }
});
ipcMain.handle('packToggle', (_, name, on) => {
  const cur = (loadSettings().packsOn || []).filter(x => x !== name);
  saveSettings({ packsOn: on ? [...cur, name] : cur });
  return true;
});
ipcMain.handle('packDel', (_, name) => {
  name = path.basename(String(name));
  fs.rmSync(path.join(packsDir(), name), { force: true });
  saveSettings({ packsOn: (loadSettings().packsOn || []).filter(x => x !== name) });
  for (const v of VERSIONS) {
    try {
      fs.rmSync(path.join(instDir(v), 'resourcepacks', name), { force: true });
      editPackList(instDir(v), arr => arr.filter(x => x !== 'file/' + name));
    } catch {}
  }
  return true;
});
ipcMain.handle('packsOpen', () => { fs.mkdirSync(packsDir(), { recursive: true }); return shell.openPath(packsDir()); });

// ---------- скин ----------
const skinFile = () => path.join(app.getPath('userData'), 'skin.png');
// варианты под модель с широкими (wide) и тонкими (slim, Alex) руками: игра берёт нужный по нику
const skinVar = kind => path.join(app.getPath('userData'), 'skin_' + kind + '.png');
ipcMain.handle('skinSave', (_, b64, wideB64, slimB64) => {
  fs.writeFileSync(skinFile(), Buffer.from(b64, 'base64'));
  if (wideB64) fs.writeFileSync(skinVar('wide'), Buffer.from(wideB64, 'base64'));
  if (slimB64) fs.writeFileSync(skinVar('slim'), Buffer.from(slimB64, 'base64'));
  return true;
});
ipcMain.handle('skinGet', () => fs.existsSync(skinFile()) ? 'data:image/png;base64,' + fs.readFileSync(skinFile()).toString('base64') : null);
ipcMain.handle('skinClear', () => { for (const f of [skinFile(), skinVar('wide'), skinVar('slim')]) fs.rmSync(f, { force: true }); return true; });

// ---------- свои плащи ----------
const capesDir = () => path.join(app.getPath('userData'), 'capes');
const capesIdx = () => path.join(capesDir(), 'index.json');
const capesMeta = () => { try { return JSON.parse(fs.readFileSync(capesIdx(), 'utf8')); } catch { return {}; } };
ipcMain.handle('capeList', () => {
  const m = capesMeta();
  return Object.keys(m).filter(id => /^u\d+$/.test(id) && fs.existsSync(path.join(capesDir(), id + '.png')))
    .map(id => ({ id, name: m[id], data: 'data:image/png;base64,' + fs.readFileSync(path.join(capesDir(), id + '.png')).toString('base64') }));
});
ipcMain.handle('capeAdd', (_, name, b64) => {
  fs.mkdirSync(capesDir(), { recursive: true });
  const id = 'u' + Date.now();
  fs.writeFileSync(path.join(capesDir(), id + '.png'), Buffer.from(String(b64), 'base64'));
  const m = capesMeta(); m[id] = String(name).slice(0, 24);
  fs.writeFileSync(capesIdx(), JSON.stringify(m));
  return id;
});
ipcMain.handle('capeDel', (_, id) => {
  if (!/^u\d+$/.test(String(id))) return false;
  fs.rmSync(path.join(capesDir(), id + '.png'), { force: true });
  const m = capesMeta(); delete m[id];
  fs.writeFileSync(capesIdx(), JSON.stringify(m));
  return true;
});

/** Ресурспак, подменяющий все стандартные скины (офлайн-ник получает один из 9 по UUID) вашим скином. */
function prepareSkin(mc, on) {
  const gd = instDir(mc), name = 'EspadaSkin';
  const packDir = path.join(gd, 'resourcepacks', name);
  fs.rmSync(packDir, { recursive: true, force: true });
  const enable = on && fs.existsSync(skinFile());
  if (enable) {
    fs.mkdirSync(packDir, { recursive: true });
    fs.writeFileSync(path.join(packDir, 'pack.mcmeta'), JSON.stringify({
      pack: { description: 'Espada skin', pack_format: 75, supported_formats: { min_inclusive: 34, max_inclusive: 99 } }
    }));
    for (const kind of ['wide', 'slim']) {
      const dir = path.join(packDir, 'assets', 'minecraft', 'textures', 'entity', 'player', kind);
      fs.mkdirSync(dir, { recursive: true });
      const src = fs.existsSync(skinVar(kind)) ? skinVar(kind) : skinFile();
      for (const n of ['alex', 'ari', 'efe', 'kai', 'makena', 'noor', 'steve', 'sunny', 'zuri'])
        fs.copyFileSync(src, path.join(dir, n + '.png'));
    }
  }
  // включаем/выключаем пак в options.txt
  const opt = path.join(gd, 'options.txt');
  const lines = fs.existsSync(opt) ? fs.readFileSync(opt, 'utf8').split(/\r?\n/).filter(l => l !== '') : [];
  const i = lines.findIndex(l => l.startsWith('resourcePacks:'));
  let arr = ['vanilla'];
  if (i >= 0) { try { arr = JSON.parse(lines[i].slice('resourcePacks:'.length)); } catch {} }
  arr = arr.filter(x => x !== 'file/' + name);
  if (enable) arr.push('file/' + name);
  const line = 'resourcePacks:' + JSON.stringify(arr);
  if (i >= 0) lines[i] = line; else lines.push(line);
  fs.mkdirSync(gd, { recursive: true });
  fs.writeFileSync(opt, lines.join('\n') + '\n');
  return enable;
}

let gameRunning = false;


// ---------- косметика: плащи, крылья, шляпы, нимбы ----------
// Лаунчер кладёт выбор в <игра>/config/espada-cosmetics.json (+ espada-cosmetic.png), мод читает эти файлы при входе в мир.
const cosFile = v => path.join(instDir(v), 'config', 'espada-cosmetics.json');
const COS_TYPES = ['cape', 'wings', 'halo', 'hat'];
function writeCosmetics(version, p) {
  const dir = path.join(instDir(version), 'config'), png = path.join(dir, 'espada-cosmetic.png');
  if (!p || !p.id) { fs.rmSync(cosFile(version), { force: true }); fs.rmSync(png, { force: true }); return null; }
  if (!COS_TYPES.includes(p.type)) throw new Error('неизвестный тип косметики');
  fs.mkdirSync(dir, { recursive: true });
  const out = { id: String(p.id).slice(0, 16), name: String(p.name || '').slice(0, 40), type: p.type, kind: p.kind ? String(p.kind).slice(0, 24) : null,
    animated: !!p.animated, params: p.params && typeof p.params === 'object' ? p.params : null, texture: null };
  if (typeof p.png === 'string' && p.png.length < 4e6 && /^[A-Za-z0-9+/=]+$/.test(p.png)) {
    fs.writeFileSync(png, Buffer.from(p.png, 'base64')); out.texture = 'espada-cosmetic.png';
  } else fs.rmSync(png, { force: true });
  const tmp = cosFile(version) + '.part';
  fs.writeFileSync(tmp, JSON.stringify(out, null, 2)); fs.renameSync(tmp, cosFile(version));
  return out;
}
ipcMain.handle('cosmeticsApply', (_, { version, item } = {}) => {
  try {
    if (!VERSIONS.includes(version)) version = VERSIONS[0];
    const o = writeCosmetics(version, item);
    log(o ? 'Косметика выбрана: ' + o.name : 'Косметика снята');
    return { ok: true, running: gameRunning, type: o && o.type };
  } catch (e) { log('Косметика: ' + e.message); return { ok: false, err: e.message }; }
});
// ---------- скин по ссылке (для SkinsRestorer на сервере) ----------
// Лаунчер скачивает PNG по https-ссылке (для предпросмотра) и кладёт ссылку в <игра>/config/espada-skin-url.txt,
// мод при входе на сервер сам отправляет команду «/skin url <ссылка>», и скин видят все игроки.
const SKIN_URL_RE = /^https:\/\/[^\s"'\\<>]{4,400}$/;
const skinUrlFile = v => path.join(instDir(v), 'config', 'espada-skin-url.txt');
function writeSkinUrl(version, url, slim) {
  const f = skinUrlFile(version);
  url = String(url || '').trim();
  if (!url) { fs.rmSync(f, { force: true }); return false; }
  if (!SKIN_URL_RE.test(url)) throw new Error('ссылка на скин должна начинаться с https://');
  fs.mkdirSync(path.dirname(f), { recursive: true });
  fs.writeFileSync(f, url + '\n' + (slim ? 'slim' : 'classic') + '\n');
  return true;
}
function fetchPng(url, redirects = 3) {
  return new Promise((resolve, reject) => {
    if (!SKIN_URL_RE.test(url)) return reject(new Error('нужна прямая ссылка https:// на PNG'));
    const req = require('https').get(url, { headers: { 'User-Agent': 'Espada-Launcher' }, timeout: 10000 }, res => {
      if ([301, 302, 303, 307, 308].includes(res.statusCode) && res.headers.location && redirects > 0) {
        res.resume();
        let next; try { next = new URL(res.headers.location, url).toString(); } catch { return reject(new Error('неверный редирект')); }
        return fetchPng(next, redirects - 1).then(resolve, reject);
      }
      if (res.statusCode !== 200) { res.resume(); return reject(new Error('сервер ответил ' + res.statusCode)); }
      const chunks = []; let n = 0;
      res.on('data', c => { n += c.length; if (n > 1048576) req.destroy(new Error('файл больше 1 МБ')); else chunks.push(c); });
      res.on('end', () => {
        const b = Buffer.concat(chunks);
        if (b.length < 8 || b.readUInt32BE(0) !== 0x89504e47) return reject(new Error('это не PNG'));
        resolve(b);
      });
      res.on('error', reject);
    });
    req.on('timeout', () => req.destroy(new Error('время ожидания истекло')));
    req.on('error', reject);
  });
}
ipcMain.handle('skinFetch', async (_, url) => {
  try { const b = await fetchPng(String(url || '').trim()); return { ok: true, data: 'data:image/png;base64,' + b.toString('base64') }; }
  catch (e) { return { ok: false, err: e.message }; }
});

/** Кнопка «Применить»: кладёт скин в игру сразу и проверяет, что пак реально на месте и включён. */
ipcMain.handle('skinApply', (_, { version, skinUrl, skinSlim } = {}) => {
  try {
    if (!VERSIONS.includes(version)) version = VERSIONS[0];
    if (!fs.existsSync(skinFile())) return { ok: false, err: 'скин не выбран' };
    writeSkinUrl(version, skinUrl, skinSlim);
    if (!prepareSkin(version, true)) return { ok: false, err: 'не удалось создать пак' };
    const gd = instDir(version);
    const png = path.join(gd, 'resourcepacks', 'EspadaSkin', 'assets', 'minecraft', 'textures', 'entity', 'player', 'wide', 'steve.png');
    const opt = fs.existsSync(path.join(gd, 'options.txt')) ? fs.readFileSync(path.join(gd, 'options.txt'), 'utf8') : '';
    if (!fs.existsSync(png)) return { ok: false, err: 'файлы скина не записались' };
    if (!opt.includes('file/EspadaSkin')) return { ok: false, err: 'пак не включился в настройках игры' };
    log('Скин применён');
    return { ok: true, running: gameRunning };
  } catch (e) { log('Скин: ' + e.message); return { ok: false, err: e.message }; }
});

ipcMain.handle('play', async (_, { nick, version, ram, cfg, skinOn, cosmetic, skinUrl, skinSlim, ui = {} }) => {
  try {
    if (!/^[A-Za-z0-9_]{3,16}$/.test(nick)) throw new Error('Ник: 3–16 символов, латиница, цифры, _');
    const id = await prepareFabric(version);
    await prepareMods(version);
    try { await preparePerf(version, ui); } catch (e) { log('Моды производительности: ' + e.message); }
    try { const n = preparePacks(version); if (n) log('Ресурспаки подключены: ' + n); } catch (e) { log('Ресурспаки: ' + e.message); }
    try { if (prepareSkin(version, !!skinOn)) log('Скин подключён'); } catch (e) { log('Скин: ' + e.message); }
    try { writeCosmetics(version, cosmetic); } catch (e) { log('Косметика: ' + e.message); }
    try { writeSkinUrl(version, skinUrl, skinSlim); } catch (e) { log('Скин по ссылке: ' + e.message); }
    const javaPath = await prepareJava();
    if (cfg) writeCfg(version, cfg);
    const c = new Client();
    c.on('debug', log); c.on('data', log);
    c.on('progress', p => win.webContents.send('progress', p));
    c.on('close', () => { gameRunning = false; log('Игра закрыта'); win.webContents.send('closed'); });
    log('Запуск…');
    const proc = await c.launch({
      authorization: Authenticator.getAuth(nick),
      root: ROOT,
      javaPath,
      version: { number: version, type: 'release', custom: id },
      memory: { max: clampInt(ram, 2, 32) + 'G', min: '1G' },
      overrides: { gameDirectory: instDir(version) }
    });
    if (!proc) throw new Error('Игра не запустилась (подробности выше в журнале)');
    gameRunning = true;
    return { ok: true };
  } catch (e) { log('Ошибка: ' + e.message); return { ok: false }; }
});

// ---------- автообновление (GitHub Releases) ----------
let updater = null, updReady = false, updVer = '';
const whatsFile = () => path.join(app.getPath('userData'), 'whatsnew.json');
/** Заметки релиза приходят HTML-ом (или массивом) — превращаем в обычный текст. */
function notesText(n) {
  if (!n) return '';
  if (Array.isArray(n)) n = n.map(x => x && x.note || '').join('\n');
  return String(n)
    .replace(/<li[^>]*>/gi, '• ').replace(/<\/(li|p|h\d|div|ul|ol)>/gi, '\n').replace(/<br\s*\/?>/gi, '\n')
    .replace(/<[^>]+>/g, '')
    .replace(/&nbsp;/g, ' ').replace(/&lt;/g, '<').replace(/&gt;/g, '>').replace(/&quot;/g, '"').replace(/&#39;/g, "'").replace(/&amp;/g, '&')
    .replace(/\n{3,}/g, '\n\n').trim().slice(0, 4000);
}
const sendUpd = d => win && !win.isDestroyed() && win.webContents.send('update', d);
ipcMain.handle('appInfo', () => ({ version: app.getVersion(), packaged: app.isPackaged }));
ipcMain.handle('updInstall', () => { if (updReady && updater) updater.quitAndInstall(); return updReady; });
/** Ручная проверка из «Опций». */
ipcMain.handle('updCheck', async () => {
  if (!updater) return { state: 'dev' };
  if (updReady) return { state: 'ready', version: updVer };
  try {
    const r = await updater.checkForUpdates();
    const avail = r && (r.isUpdateAvailable !== undefined ? r.isUpdateAvailable : !!r.downloadPromise);
    return avail ? { state: 'available', version: r.updateInfo.version } : { state: 'none', version: app.getVersion() };
  } catch (e) { return { state: 'error', message: e && e.message || String(e) }; }
});
/** «Что нового» — показывается один раз после установки обновления. */
ipcMain.handle('whatsNew', () => {
  try {
    const w = JSON.parse(fs.readFileSync(whatsFile(), 'utf8'));
    fs.rmSync(whatsFile(), { force: true });
    return w && w.version === app.getVersion() ? w : null;
  } catch { return null; }
});
function setupUpdater() {
  if (!app.isPackaged) return; // в режиме разработки обновлений нет
  try { ({ autoUpdater: updater } = require('electron-updater')); } catch (e) { log('Автообновление недоступно: ' + e.message); return; }
  updater.autoDownload = true;
  updater.autoInstallOnAppQuit = true;
  updater.on('update-available', i => { updVer = i.version; sendUpd({ state: 'available', version: i.version, notes: notesText(i.releaseNotes) }); });
  updater.on('download-progress', p => sendUpd({ state: 'progress', percent: p.percent }));
  updater.on('update-downloaded', i => {
    updReady = true; updVer = i.version;
    const notes = notesText(i.releaseNotes);
    try { fs.writeFileSync(whatsFile(), JSON.stringify({ version: i.version, notes })); } catch {}
    sendUpd({ state: 'ready', version: i.version, notes });
  });
  updater.on('error', e => sendUpd({ state: 'error', message: e && e.message || String(e) }));
  updater.checkForUpdates().catch(() => {});
}

// ни одна неожиданная ошибка не должна показывать системное окно «Uncaught Exception»
process.on('uncaughtException', e => log('Ошибка: ' + (e && e.message || e)));
process.on('unhandledRejection', e => log('Ошибка: ' + (e && e.message || e)));
// второй экземпляр лаунчера не запускаем — иначе два процесса пишут в одну папку игры
const gotLock = app.requestSingleInstanceLock();
if (!gotLock) app.quit();
else app.on('second-instance', () => { if (win) { if (win.isMinimized()) win.restore(); win.focus(); } });

app.whenReady().then(() => {
  if (!gotLock) return;
  win = new BrowserWindow({ width: 920, height: 612, useContentSize: true, frame: false, resizable: false, autoHideMenuBar: true, backgroundColor: '#0a0608',
    icon: path.join(__dirname, 'icon.png'),
    webPreferences: { preload: path.join(__dirname, 'preload.js'), backgroundThrottling: true } });
  win.loadFile('index.html');
  win.webContents.once('did-finish-load', () => setTimeout(setupUpdater, 3000));
});
app.on('window-all-closed', () => app.quit());
