#!/usr/bin/env python3
"""
產生 Google Play 商店截圖（手機、7 吋平板、10 吋平板 × zh-TW、en-US）。

用法（Windows，從 repo 根目錄；只用 Python 標準函式庫）：
    python tools/scripts/store-screenshots.py [--out DIR] [--android-tools D:\\git\\Android]
        [--devices phone tablet-7 tablet-10] [--locales zh-TW en-US] [--skip-build] [--reseed]

做的事：
  1. 開模擬器 poc34（port 5656、不碰實機）、建 release 版、安裝、把 CC0 歌曲推進手機。
  2. 種子資料（只做一次，存在 .odin/tmp/store-shots/seed.db）：用 App 本身建 3 個遊戲，
     再由腳本「自動遊玩」（用 adb 在對的時間點按對的位置）玩出成績。
  3. 每個 裝置尺寸 × 語系：還原種子資料、切語言、切主題、逐頁截圖；遊玩中的畫面用自動遊玩連拍。
  4. 輸出 <out>/<語系>/<裝置>/NN-說明.png（24 位元 PNG、無 alpha）。

自動遊玩原理：從 App 的資料庫讀譜面，算出每個點的螢幕座標與時間；遊戲一開始 App 會 requestAudioFocus，
腳本從 logcat 取那個時間當歌曲起點 T0，在手機上跑一支 sh 腳本，到時間就 `input tap/swipe`。
需要 `adb root`（只能用模擬器）。

歌曲（皆 CC0，來源與授權見 SONGS）；絕不使用手機上其他歌曲。
"""
import argparse
import hashlib
import json
import os
import re
import shutil
import sqlite3
import struct
import subprocess
import sys
import threading
import time
import urllib.request
import xml.etree.ElementTree as ET
import zlib

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
PKG = 'com.ruru.rubato'
SERIAL = 'emulator-5656'
RES = os.path.join(ROOT, 'android', 'app', 'src', 'main', 'res')

# (檔名, 網址, 授權)；檔名即手機上的檔名
SONGS = [
    ('Awake.mp3', 'https://opengameart.org/sites/default/files/awake10_megaWall.mp3',
     'Awake! (Megawall-10) by cynicmusic, CC0 1.0, https://opengameart.org/content/awake-megawall-10'),
    ('Battle Theme A.mp3', 'https://opengameart.org/sites/default/files/battleThemeA.mp3',
     'Battle Theme A by cynicmusic (The Cynic Project), CC0 1.0, https://opengameart.org/content/battle-theme-a'),
    ('Town Theme.mp3', 'https://opengameart.org/sites/default/files/TownTheme.mp3',
     'Town Theme RPG by cynicmusic, CC0 1.0, https://opengameart.org/content/town-theme-rpg'),
    ('8bit Bossa.mp3', 'https://opengameart.org/sites/default/files/8bit%20Bossa.mp3',
     'Bossa Nova (8bit Bossa) by Joth, CC0 1.0, https://opengameart.org/content/bossa-nova'),
]

# 內建示範歌 bright song（haruta，CC0）不用推，App 自己帶；遊戲資料 seed 時已含

# 裝置：邏輯尺寸（遊玩區 16:9 的像素）、density、平板有 taskbar 要多留高度再裁掉
PROFILES = {
    'phone': dict(w=1920, h=1080, density=360),
    'tablet-7': dict(w=1920, h=1080, density=280),
    'tablet-10': dict(w=2560, h=1440, density=320),
}

# 要建的遊戲（歌檔名、範圍秒、自動遊玩的品質：每 N 個漏 1 個 / 時間偏移 ms）
GAMES = [
    dict(key='battle', file='Battle Theme A.mp3', start=14.0, end=38.0, drop=0, bias=0),
    dict(key='awake', file='Awake.mp3', start=11.0, end=30.0, drop=9, bias=0),
    dict(key='bossa', file='8bit Bossa.mp3', start=12.0, end=40.0, drop=4, bias=35),
]

BIAS = -30
COMP_MS = 30.0
JUDGE_LAG_MS = 50.0
LEAD_EXTRA_MS = 1000.0
T_PRE_PASSES = 1.0

ADB = 'adb'
TMP = os.path.join(ROOT, '.odin', 'tmp', 'store-shots')
OUT_SIZE_LOG = []


def log(*a):
    print(*a, flush=True)


# ---------------------------------------------------------------- adb

def adb(*args, check=False, timeout=120):
    r = subprocess.run([ADB, '-s', SERIAL] + [str(a) for a in args], capture_output=True, timeout=timeout)
    if check and r.returncode != 0:
        raise RuntimeError('adb %s failed: %s' % (args, r.stderr.decode('utf8', 'replace')))
    return r.stdout


def sh(cmd, **k):
    return adb('shell', cmd, **k).decode('utf8', 'replace')


def emu_running():
    r = subprocess.run([ADB, 'devices'], capture_output=True, text=True).stdout
    return SERIAL in r


def start_emulator(tools):
    if emu_running():
        return
    env = dict(os.environ, ANDROID_AVD_HOME=os.path.join(tools, 'avd'), ANDROID_SDK_ROOT=os.path.join(tools, 'sdk'))
    emu = os.path.join(tools, 'sdk', 'emulator', 'emulator.exe')
    os.makedirs(TMP, exist_ok=True)
    subprocess.Popen([emu, '-avd', 'poc34', '-read-only', '-port', '5656', '-gpu', 'swiftshader_indirect',
                      '-no-audio', '-no-snapshot'], env=env,
                     stdout=open(os.path.join(TMP, 'emulator.log'), 'w'), stderr=subprocess.STDOUT)
    log('等模擬器開機…')
    t = time.time()
    while time.time() - t < 300:
        if emu_running() and sh('getprop sys.boot_completed').strip() == '1':
            return
        time.sleep(3)
    raise RuntimeError('模擬器開不起來')


def stop_emulator():
    subprocess.run([ADB, '-s', SERIAL, 'emu', 'kill'], capture_output=True)


# ---------------------------------------------------------------- 字串（照語系）

class Strings:
    def __init__(self):
        self.maps = {}

    def load(self, locale):
        d = 'values-b+zh+Hant' if locale.startswith('zh') else 'values'
        if d in self.maps:
            return
        m = {}
        for e in ET.parse(os.path.join(RES, d, 'strings.xml')).getroot().iter('string'):
            v = (e.text or '').strip()
            if len(v) >= 2 and v[0] == '"' and v[-1] == '"':
                v = v[1:-1]
            v = v.replace("\\'", "'").replace('\\"', '"').replace('\\n', '\n').replace('\\u2026', '\u2026')
            m[e.get('name')] = v
        self.maps[d] = m

    def get(self, locale, name):
        d = 'values-b+zh+Hant' if locale.startswith('zh') else 'values'
        self.load(locale)
        return self.maps[d][name]


STR = Strings()
LOCALE = 'en-US'


def S(name):
    return STR.get(LOCALE, name)


# ---------------------------------------------------------------- UI 操作

class Node:
    def __init__(self, text, desc, b):
        self.text, self.desc = text, desc
        self.x1, self.y1, self.x2, self.y2 = b
        self.cx, self.cy = (b[0] + b[2]) // 2, (b[1] + b[3]) // 2


def dump_nodes():
    for _ in range(8):
        adb('shell', 'uiautomator dump /sdcard/ui.xml')
        raw = adb('exec-out', 'cat', '/sdcard/ui.xml')
        try:
            root = ET.fromstring(raw[raw.index(b'<'):])
        except Exception:
            time.sleep(0.5)
            continue
        out = []
        for n in root.iter('node'):
            b = list(map(int, re.findall(r'\d+', n.get('bounds'))))
            out.append(Node(n.get('text') or '', n.get('content-desc') or '', b))
        return out
    return []


def find(labels, nodes=None, exact=True):
    if isinstance(labels, str):
        labels = [labels]
    for n in nodes if nodes is not None else dump_nodes():
        t = n.text or n.desc
        for l in labels:
            if (t == l) if exact else (l in t):
                return n
    return None


def find_retry(labels, tries=6, delay=1.0):
    for _ in range(tries):
        n = find(labels)
        if n:
            return n
        time.sleep(delay)
    return None


def press_end_or_tap(n):
    """「結束」要在 2 秒內連按兩下（第一下會變成『再按一次結束』）；其他按鈕按一下"""
    if n.text in (S('s5_end'), S('s6_end_confirm')):
        adb('shell', 'input tap %d %d; sleep 0.4; input tap %d %d' % (n.cx, n.cy, n.cx, n.cy))
    else:
        adb('shell', 'input tap %d %d' % (n.cx, n.cy))
    time.sleep(1.0)


def wait_for(labels, timeout=30, exact=True, gone=False):
    t = time.time()
    while time.time() - t < timeout:
        n = find(labels, exact=exact)
        if (n is None) == gone:
            return n
        time.sleep(0.4)
    raise RuntimeError('等不到畫面文字：%s' % (labels,))


def tap_node(n, wait=1.2):
    adb('shell', 'input tap %d %d' % (n.cx, n.cy))
    time.sleep(wait)


def tap_text(labels, timeout=20, exact=True, wait=1.2):
    n = wait_for(labels, timeout, exact)
    tap_node(n, wait)
    return n


def back():
    adb('shell', 'input keyevent BACK')
    time.sleep(1.0)


# ---------------------------------------------------------------- 截圖

def raw_to_png(raw, path, crop_y=0, crop_h=None):
    w, h, fmt = struct.unpack('<III', raw[:12])
    px = raw[12:12 + w * h * 4]
    rgb = bytearray(w * h * 3)
    rgb[0::3] = px[0::4]
    rgb[1::3] = px[1::4]
    rgb[2::3] = px[2::4]
    ch = crop_h or h
    rows = [b'\x00' + bytes(rgb[(crop_y + y) * w * 3:(crop_y + y + 1) * w * 3]) for y in range(ch)]
    data = b''.join(rows)

    def chunk(t, d):
        c = struct.pack('>I', len(d)) + t + d
        return c + struct.pack('>I', zlib.crc32(t + d) & 0xffffffff)

    png = b'\x89PNG\r\n\x1a\n' + chunk(b'IHDR', struct.pack('>IIBBBBB', w, ch, 8, 2, 0, 0, 0)) \
        + chunk(b'IDAT', zlib.compress(data, 6)) + chunk(b'IEND', b'')
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, 'wb') as f:
        f.write(png)
    return w, ch


class Shooter:
    """一個 裝置 × 語系 的輸出位置與裁切"""

    def __init__(self, out_dir, prof):
        self.out_dir = out_dir
        self.prof = prof
        self.taskbar = 0
        self.surface_h = prof['h']

    def shot(self, name, play=False, raw=None):
        raw = raw or adb('exec-out', 'screencap')
        if play:
            top = max(0, (self.surface_h - self.prof['h']) // 2)
            crop_y = top
        else:
            crop_y = 0
        size = raw_to_png(raw, os.path.join(self.out_dir, name), crop_y, self.prof['h'])
        log('  截圖', name, '%dx%d' % size)
        OUT_SIZE_LOG.append((os.path.join(self.out_dir, name), size))


# ---------------------------------------------------------------- 裝置設定

def setup_system(prof):
    sh('settings put global sysui_demo_allowed 1')
    sh('settings put secure immersive_mode_confirmations confirmed')
    sh('settings put global window_animation_scale 0; settings put global transition_animation_scale 0; '
       'settings put global animator_duration_scale 0')
    sh('cmd overlay enable com.android.internal.systemui.navbar.gestural')
    # 平板的 taskbar 設成不固定（失敗也沒關係，後面會用裁切處理）
    sh("sed -i 's#<boolean name=\"TASKBAR_PINNING_KEY\"[^>]*/>##' /data/data/com.android.launcher3/shared_prefs/com.android.launcher3.prefs.xml")
    sh('wm size %dx%d; wm density %d' % (prof['w'], prof['h'], prof['density']))
    time.sleep(2)


def taskbar_height():
    """平板的 taskbar（navigationBars 的 insets）高度；沒有就回 0"""
    m = re.search(r'type=navigationBars frame=\[(\d+),(\d+)\]\[(\d+),(\d+)\]', sh('dumpsys window'))
    return int(m.group(4)) - int(m.group(2)) if m else 0


def measure_surface(shooter):
    """sw ≥ 600dp 的裝置底部會出現 taskbar：把 wm size 的高度加上 taskbar，截圖時裁掉，畫面維持 16:9"""
    prof = shooter.prof
    shooter.surface_h = prof['h']
    if prof['h'] * 160 / prof['density'] < 600:
        return
    launch_app()
    tb = taskbar_height()
    if tb > 0:
        sh('wm size %dx%d' % (prof['w'], prof['h'] + tb))
        time.sleep(2)
        shooter.surface_h = prof['h'] + tb


def launch_app():
    sh('am force-stop %s' % PKG)
    sh('am start -n %s/.MainActivity' % PKG)
    time.sleep(2.5)


def demo_bar():
    for c in ('enter', 'clock -e hhmm 1000', 'battery -e level 100 -e plugged false',
              'network -e wifi show -e level 4 -e fully true -e mobile show -e datatype none -e level 4 -e fully true',
              'notifications -e visible false'):
        sh('am broadcast -a com.android.systemui.demo -e command %s' % c)


def set_locale(loc):
    sh('cmd locale set-app-locales %s --locales %s' % (PKG, loc))
    time.sleep(1.5)


def remap_song_uris(seed_db):
    """歌曲每次重新掃進 MediaStore，id 會變：把種子資料庫裡的 song_uri 換成目前的 id，回傳要推的檔案路徑"""
    rows = sh('content query --uri content://media/external/audio/media --projection _id:_display_name')
    ids = dict((m.group(2).strip(), m.group(1)) for m in re.finditer(r'_id=(\d+), _display_name=(.*)', rows))
    out = os.path.join(TMP, 'seed-run.db')
    shutil.copyfile(seed_db, out)
    con = sqlite3.connect(out)
    for gid, fn in con.execute("select id, song_file_name from game where song_source='media_store'").fetchall():
        if fn not in ids:
            raise RuntimeError('MediaStore 找不到 ' + fn)
        con.execute('update game set song_uri=? where id=?', ('content://media/external/audio/media/' + ids[fn], gid))
    con.commit()
    con.close()
    return out


def fresh_app(seed_db=None):
    sh('am force-stop %s' % PKG)
    sh('pm clear %s' % PKG)
    sh('pm grant %s android.permission.READ_MEDIA_AUDIO' % PKG)
    sh('pm grant %s android.permission.POST_NOTIFICATIONS' % PKG)
    if seed_db:
        push_db(remap_song_uris(seed_db))


def push_db(path):
    uid = sh('stat -c %%u /data/data/%s' % PKG).strip()
    adb('push', path, '/data/local/tmp/rubato.db')
    sh('mkdir -p /data/data/%s/databases; rm -f /data/data/%s/databases/rubato.db*; '
       'cp /data/local/tmp/rubato.db /data/data/%s/databases/rubato.db; '
       'chown %s:%s /data/data/%s/databases /data/data/%s/databases/rubato.db; '
       'chmod 660 /data/data/%s/databases/rubato.db; restorecon -R /data/data/%s/databases'
       % (PKG, PKG, PKG, uid, uid, PKG, PKG, PKG, PKG))


def pull_db(path):
    sh('am force-stop %s' % PKG)
    adb('pull', '/data/data/%s/databases/rubato.db' % PKG, path)
    return sqlite3.connect(path)


# ---------------------------------------------------------------- 歌曲

def ensure_songs(tools_cache):
    os.makedirs(tools_cache, exist_ok=True)
    sh('mkdir -p /sdcard/Music; rm -f /sdcard/Music/*')
    for name, url, lic in SONGS:
        p = os.path.join(tools_cache, name)
        if not os.path.exists(p):
            log('下載', name)
            req = urllib.request.Request(url, headers={'User-Agent': 'Mozilla/5.0'})
            with urllib.request.urlopen(req, timeout=120) as r, open(p, 'wb') as f:
                f.write(r.read())
        adb('push', p, '/sdcard/Music/' + name, check=True)
        enc = name.replace(' ', '%20')
        sh('am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d file:///sdcard/Music/%s' % enc)
    time.sleep(4)
    rows = sh('content query --uri content://media/external/audio/media --projection _display_name:duration')
    for name, _, _ in SONGS:
        if name not in rows or re.search(re.escape(name) + r',\s*duration=NULL', rows):
            raise RuntimeError('MediaStore 還沒掃到 ' + name)


# ---------------------------------------------------------------- 自動遊玩

def sweep_y(chart, t):
    sw = chart['sweep']
    P, o, yt, yb = sw['periodMs'], sw['originMs'], sw['yTop'], sw['yBot']
    ph = (t - o) / P
    n = int(ph // 1)
    f = ph - n
    down = (sw['firstDir'] == 'down') == (n % 2 == 0)
    return yt + f * (yb - yt) if down else yb - f * (yb - yt)


def play_layout(w, h):
    """PlayLayout.fit：遊玩區固定 16:9、置中"""
    aspect = 16 / 9
    if w / h > aspect:
        width = h * aspect
        return (w - width) / 2, 0.0, width, float(h)
    height = w / aspect
    return 0.0, (h - height) / 2, float(w), height


def build_events(chart, rs, re_, surf_w, surf_h, bias=0, drop=0):
    left, top, W, H = play_layout(surf_w, surf_h)
    P = chart['sweep']['periodMs']
    lead_start = rs - T_PRE_PASSES * P - LEAD_EXTRA_MS
    off = lambda t: t + COMP_MS + JUDGE_LAG_MS + BIAS + bias - lead_start
    ev = []
    busy = -1e9
    i = 0
    notes = [n for n in sorted(chart['notes'], key=lambda n: n['t'])
             if n.get('on', True) and rs <= n['t'] < re_]
    for idx, n in enumerate(notes):
        i += 1
        t = n['t']
        k = n['k']
        end = n['p'][-1][0] if k == 'line' else t + n.get('d', 0)
        # 一次只能一根手指：長按、畫線期間有別的點，就放棄這個長按／畫線，保住後面的點擊
        if k != 'tap' and any(o['t'] < end + 80 for o in notes[idx + 1:idx + 3] if o['t'] > t):
            continue
        if t < busy or (drop and i % drop == 0):
            continue
        x = int(left + n['x'] * W)
        y = int(top + sweep_y(chart, t) * H)
        if k == 'tap':
            ev.append((off(t), 'input tap %d %d &' % (x, y)))
            busy = t + 60
        elif k == 'hold':
            ev.append((off(t), 'input swipe %d %d %d %d %d &' % (x, y, x, y, n['d'] + 30)))
            busy = t + n['d'] + 80
        elif k == 'line':
            e = n['p'][-1]
            x2 = int(left + e[1] * W)
            y2 = int(top + sweep_y(chart, e[0]) * H)
            ev.append((off(t), 'input swipe %d %d %d %d %d &' % (x, y, x2, y2, e[0] - t)))
            busy = e[0] + 100
    return ev, lead_start, off


def best_moment(chart, rs, re_):
    """挑一個畫面上點最豐富（有長按、畫線）、又已經玩了一陣子的時間，回傳歌曲時間 ms"""
    P = chart['sweep']['periodMs']
    best, bt = -1, rs + 6000
    for t in range(int(rs + 6000), int(re_ - 3000), 100):
        s = 0
        kinds = set()
        for n in chart['notes']:
            if not n.get('on', True):
                continue
            end = n['p'][-1][0] if n['k'] == 'line' else n['t'] + n.get('d', 0)
            if n['t'] - P <= t <= end + 300:
                s += {'tap': 1, 'hold': 2, 'line': 3}[n['k']]
                kinds.add(n['k'])
        s += 6 * len(kinds)
        if s > best:
            best, bt = s, t
    return bt


RUNNER_HEAD = [
    '#!/system/bin/sh',
    'while [ ! -f /data/local/tmp/t0 ]; do sleep 0.02; done',
    'sleep 0.05',
    'read S0 N0 < /data/local/tmp/t0',
    # 手機的 sh 是 32 位元運算，時間只能用「相對 T0 的毫秒」算
    'now(){ set -- $(date "+%s %N"); n=${2%??????}; n=$((1$n-1000)); R=$((($1-S0)*1000+n-N0)); }',
    'w(){ now; ms=$(($1-R-30)); if [ $ms -gt 0 ]; then sleep $((ms/1000)).$(printf %03d $((ms%1000))); fi; '
    'now; while [ $R -lt $1 ]; do now; done; }',
]


def autoplay_once(game, surf, shots_at=None, abort_after_shots=False, drop=None, bias=None):
    """
    玩 games 清單上的某個遊戲（要在清單畫面）。回傳 (結算畫面 raw 或 None, [連拍 raw])。
    game：資料庫的一列（id, difficulty, range_start_ms, range_end_ms, chart_json）
    """
    gid, diff, rs, re_, cj = game['id'], game['difficulty'], game['rs'], game['re'], game['chart']
    chart = json.loads(cj)
    ev, lead_start, off = build_events(chart, rs, re_, surf[0], surf[1],
                                      game.get('bias', 0) if bias is None else bias,
                                      game.get('drop', 0) if drop is None else drop)
    shot_offs = []
    if shots_at:
        t_star = best_moment(chart, rs, re_)
        shot_offs = [off(t_star) + d for d in shots_at]
        for i, so in enumerate(shot_offs):
            ev.append((so, 'screencap /data/local/tmp/shot%d.raw &' % i))
        ev.sort(key=lambda e: e[0])
    lines = list(RUNNER_HEAD) + ['w %d; %s' % (int(o), c) for o, c in ev] + ['wait']
    path = os.path.join(TMP, 'runner.sh')
    with open(path, 'w', newline='\n') as f:
        f.write('\n'.join(lines) + '\n')
    adb('push', path, '/data/local/tmp/runner.sh', check=True)
    sh('rm -f /data/local/tmp/t0 /data/local/tmp/shot*.raw')

    # 選遊戲、按開始
    row = [n for n in dump_nodes() if n.text == str(diff) and n.cx < surf[0] * 0.5]
    if len(row) != 1:
        raise RuntimeError('清單上找不到唯一的難度 %s（找到 %d 個）' % (diff, len(row)))
    adb('shell', 'input tap %d %d' % (surf[0] // 5, row[0].cy))
    time.sleep(1.0)
    tap_text(S('common_start'))
    skip = S('calibration_skip')
    wait_for([skip, S('how_to_confirm_start'), 'GOT IT'], timeout=60)

    focus = threading.Event()
    box = {}
    lc = subprocess.Popen([ADB, '-s', SERIAL, 'logcat', '-b', 'all', '-v', 'epoch', '-T', '1',
                           'MediaFocusControl:I', '*:S'], stdout=subprocess.PIPE, text=True, bufsize=1)

    def reader():
        for line in lc.stdout:
            if PKG in line and 'requestAudioFocus' in line:
                box['t0'] = float(line.split()[0])
                s = int(box['t0'])
                adb('shell', 'echo %d %d > /data/local/tmp/t0' % (s, int(round((box['t0'] - s) * 1000))))
                focus.set()
                return

    threading.Thread(target=reader, daemon=True).start()
    runner = subprocess.Popen([ADB, '-s', SERIAL, 'shell', 'sh', '/data/local/tmp/runner.sh'],
                              stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    time.sleep(0.4)
    for _ in range(8):
        nodes = dump_nodes()
        n = find([skip, S('how_to_confirm_start'), 'GOT IT'], nodes)
        if n is None or focus.is_set():
            if focus.is_set():
                break
            time.sleep(0.3)
            continue
        adb('shell', 'input tap %d %d' % (n.cx, n.cy))
        time.sleep(0.15)
    if not focus.wait(60):
        raise RuntimeError('沒等到遊戲開始（logcat 沒有 requestAudioFocus）')
    lc.kill()

    result = None
    frames = []
    run_ms = (ev[-1][0] if ev else 0) + 3000
    if abort_after_shots:
        time.sleep(max(shot_offs) / 1000 + 3.5)
        runner.kill()
        sh('pkill -f runner.sh')
        back()
        time.sleep(0.5)
        end = [S('s5_end'), S('s6_end_confirm')]
        for _ in range(8):
            if find(S('s1_add')):
                break
            n = find_retry(end, tries=3, delay=0.8)
            if n:
                press_end_or_tap(n)
        wait_for(S('s1_add'), timeout=15)
    else:
        runner.wait(timeout=run_ms / 1000 + 60)
        wait_for(S('s7_replay'), timeout=60)
        time.sleep(1.0)
        result = adb('exec-out', 'screencap')
    for i in range(len(shot_offs)):
        d = adb('exec-out', 'cat', '/data/local/tmp/shot%d.raw' % i)
        if len(d) > 1000:
            frames.append(d)
    return result, frames


def autoplay(game, surf, **kw):
    """autoplay_once 偶爾會卡在某個畫面（模擬器忙），失敗就存一張除錯圖、退回清單再試一次"""
    for attempt in range(3):
        try:
            return autoplay_once(game, surf, **kw)
        except RuntimeError as e:
            log('  自動遊玩失敗（第 %d 次）：%s' % (attempt + 1, e))
            try:
                raw_to_png(adb('exec-out', 'screencap'), os.path.join(TMP, 'fail-%d.png' % attempt))
            except Exception:
                pass
            sh('pkill -f runner.sh')
            for _ in range(10):
                if find(S('s1_add')):
                    break
                n = find_retry([S('s5_end'), S('s6_end_confirm'), S('common_back_to_games')], tries=2, delay=0.8)
                if n:
                    press_end_or_tap(n)
            if attempt == 2:
                raise


def load_games(con):
    games = {}
    for gid, fn, rs, re_, cj, diff, cnt in con.execute(
            'select id,song_file_name,range_start_ms,range_end_ms,chart_json,difficulty,created_at from game'):
        games[(fn or '', rs)] = dict(id=gid, file=fn, rs=rs, re=re_, chart=cj, difficulty=diff)
    return games


# ---------------------------------------------------------------- 種子

def create_game(g, w, h):
    """在 S2、S3 建一個遊戲（手機 1920×1080 density 360 的座標）"""
    tap_text(S('s1_add'))
    title = g['file'].rsplit('.', 1)[0]
    row = None
    t = time.time()
    while time.time() - t < 20:
        for n in dump_nodes():
            if n.text and n.text.lower().startswith(g['title_prefix'].lower()):
                row = n
        if row:
            break
        time.sleep(0.5)
    if not row:
        raise RuntimeError('歌曲清單沒有 ' + g['title_prefix'])
    tap_node(row, 3.0)
    wait_for(S('s3_create'), timeout=30)
    # 等波形讀完（「讀整首歌」提示消失）
    t = time.time()
    while time.time() - t < 60:
        if not any(n.text.startswith(S('s31_reading_song').split('%')[0]) for n in dump_nodes()):
            break
        time.sleep(1)
    x0, x1 = 108, 1812
    dur = g['dur']
    xs = int(x0 + (g['start'] + 0.3) / dur * (x1 - x0))
    xe = int(x0 + (g['end'] + 0.3) / dur * (x1 - x0))
    adb('shell', 'input swipe %d 319 %d 319 400' % (x0, xs))
    time.sleep(1)
    adb('shell', 'input swipe %d 319 %d 319 400' % (x1, xe))
    time.sleep(1)
    tap_text(S('s3_create'), wait=2)
    wait_for(S('common_back_to_games'), timeout=90)
    tap_text(S('common_back_to_games'))
    wait_for(S('s1_add'))


def seed(tools_cache, seed_path):
    global LOCALE
    LOCALE = 'en-US'
    log('== 建種子資料 ==')
    prof = PROFILES['phone']
    setup_system(prof)
    demo_bar()
    ensure_songs(tools_cache)
    fresh_app()
    set_locale('en-US')
    launch_app()
    wait_for(S('s1_add'), timeout=60)
    meta = {'battle': ('Battle Theme', 95.896), 'awake': ('Awake', 57.365), 'bossa': ('8bit Bossa', 59.611)}
    for g in GAMES:
        g['title_prefix'], g['dur'] = meta[g['key']]
        log('建立遊戲', g['key'])
        create_game(g, prof['w'], prof['h'])
    pull_db(os.path.join(TMP, 'seed-raw.db')).close()
    launch_app()
    wait_for(S('s1_add'), timeout=30)
    for g in GAMES:
        db = sqlite3.connect(os.path.join(TMP, 'seed-raw.db'))
        rows = db.execute('select id,difficulty,range_start_ms,range_end_ms,chart_json,song_uri from game').fetchall()
        db.close()
        cand = [r for r in rows if abs(r[2] - g['start'] * 1000) < 3000 and abs(r[3] - g['end'] * 1000) < 3500]
        if not cand:
            raise RuntimeError('資料庫找不到遊戲 ' + g['key'])
        r = cand[0]
        game = dict(id=r[0], difficulty=r[1], rs=r[2], re=r[3], chart=r[4], drop=g['drop'], bias=g['bias'])
        log('自動遊玩（種子成績）', g['key'], 'difficulty', r[1])
        result, _ = autoplay(game, (prof['w'], prof['h']))
        tap_text(S('common_back_to_games'))
        wait_for(S('s1_add'))
    con = pull_db(seed_path)
    for row in con.execute('select g.song_file_name, b.rank, b.score from best_record b join game g on g.id=b.game_id'):
        log('  成績', row)
    con.close()
    # 種子 DB 裡的主題、語言重設成預設
    con = sqlite3.connect(seed_path)
    con.execute("update settings set theme_id=NULL, language='system'")
    con.execute("delete from game where song_source='asset'")
    con.commit()
    con.close()


# ---------------------------------------------------------------- 一個 裝置 × 語系

def run_profile(dev, loc, out_root, seed_path, tools_cache):
    global LOCALE
    LOCALE = loc
    prof = PROFILES[dev]
    out_dir = os.path.join(out_root, loc, dev)
    shooter = Shooter(out_dir, prof)
    log('== %s %s ==' % (loc, dev))
    setup_system(prof)
    demo_bar()
    fresh_app(seed_path)
    set_locale(loc)
    measure_surface(shooter)
    surf = (prof['w'], shooter.surface_h)
    con = sqlite3.connect(seed_path)
    rows = con.execute('select id,difficulty,range_start_ms,range_end_ms,chart_json from game '
                       'where song_file_name like ? and range_start_ms>0', ('Battle%',)).fetchall()
    con.close()
    battle = dict(id=rows[0][0], difficulty=rows[0][1], rs=rows[0][2], re=rows[0][3], chart=rows[0][4])
    con = sqlite3.connect(seed_path)
    rows = con.execute('select id,difficulty,range_start_ms,range_end_ms,chart_json from game '
                       'where song_file_name like ? and range_start_ms>0', ('Awake%',)).fetchall()
    con.close()
    awake = dict(id=rows[0][0], difficulty=rows[0][1], rs=rows[0][2], re=rows[0][3], chart=rows[0][4])
    launch_app()
    wait_for(S('s1_add'), timeout=60)
    demo_bar()

    # ---- 星軌（預設主題）
    tap_text(S('settings_title'))
    wait_for(S('settings_theme'))
    tap_text(S('theme_1_name'))
    shooter.shot('08-themes.png')
    back()
    wait_for(S('s1_add'))

    tap_text(S('s1_add'))
    wait_for(S('s2_title_new'))
    time.sleep(1.5)
    shooter.shot('07-pick-song.png')
    back()
    wait_for(S('s1_add'))

    row = [n for n in dump_nodes() if n.text == str(battle['difficulty']) and n.cx < surf[0] * 0.5]
    adb('shell', 'input tap %d %d' % (surf[0] // 5, row[0].cy))
    time.sleep(1)
    tap_text(S('s1_edit'))
    wait_for(S('s8_undo') if 's8_undo' in STR.maps.get('values', {}) else 'Undo', timeout=20, exact=True) \
        if False else time.sleep(3.5)
    shooter.shot('05-editor.png')
    back()
    time.sleep(1)
    if find(S('s1_add')) is None:
        back()
    wait_for(S('s1_add'))

    _, frames = autoplay(battle, surf, shots_at=[-450, 0, 450], abort_after_shots=True)
    if frames:
        shooter.shot('01-play-star-trail.png', play=True, raw=frames[min(1, len(frames) - 1)])
    for _ in range(4):
        # 模擬器忙的時候時間會飄，評級不到 A 就重玩（最多 4 次）
        result, _ = autoplay(awake, surf)
        if any(n.text in ('S+', 'S', 'A+', 'A') for n in dump_nodes()):
            break
        tap_text(S('common_back_to_games'))
        wait_for(S('s1_add'))
    shooter.shot('03-result.png', raw=result)
    tap_text(S('common_back_to_games'))
    wait_for(S('s1_add'))

    # ---- 初雪
    tap_text(S('settings_title'))
    wait_for(S('settings_theme'))
    tap_text(S('theme_2_name'))
    time.sleep(1)
    back()
    wait_for(S('s1_add'))
    time.sleep(1)
    n = find(S('common_start'))
    shooter.shot('04-games.png')

    tap_text(S('s1_add'))
    wait_for(S('s2_title_new'))
    time.sleep(1)
    n = [n for n in dump_nodes() if n.text.startswith('Awake')]
    tap_node(n[0], 3.0)
    wait_for(S('s3_create'), timeout=30)
    time.sleep(6)
    ns = dump_nodes()
    plus = sorted([n for n in ns if n.text == '＋'], key=lambda n: n.cx)
    minus = sorted([n for n in ns if n.text == '－'], key=lambda n: n.cx)
    if len(plus) == 2 and len(minus) == 2:
        # 每按一下 1 秒：範圍縮成 0:11–0:30
        adb('shell', 'for i in $(seq 11); do input tap %d %d; done' % (plus[0].cx, plus[0].cy))
        adb('shell', 'for i in $(seq 27); do input tap %d %d; done' % (minus[1].cx, minus[1].cy))
        time.sleep(1)
    shooter.shot('06-range.png')
    back()
    time.sleep(1)
    if find(S('s1_add')) is None:
        back()
    wait_for(S('s1_add'))

    _, frames = autoplay(battle, surf, shots_at=[-450, 0, 450], abort_after_shots=True)
    if frames:
        shooter.shot('02-play-first-snow.png', play=True, raw=frames[min(1, len(frames) - 1)])
    sh('wm size reset; wm density reset')


# ---------------------------------------------------------------- main

def main():
    global ADB, TMP
    ap = argparse.ArgumentParser()
    ap.add_argument('--out', default=r'D:\git\dev_docs\Rubato\store\screenshots')
    ap.add_argument('--android-tools', default=r'D:\git\Android')
    ap.add_argument('--devices', nargs='+', default=list(PROFILES))
    ap.add_argument('--locales', nargs='+', default=['zh-TW', 'en-US'])
    ap.add_argument('--skip-build', action='store_true')
    ap.add_argument('--reseed', action='store_true')
    ap.add_argument('--keep-emulator', action='store_true')
    a = ap.parse_args()
    tools = a.android_tools
    ADB = os.path.join(tools, 'sdk', 'platform-tools', 'adb.exe')
    os.makedirs(TMP, exist_ok=True)
    tools_cache = os.path.join(TMP, 'songs')
    seed_path = os.path.join(TMP, 'seed.db')

    start_emulator(tools)
    subprocess.run([ADB, '-s', SERIAL, 'root'], capture_output=True)
    time.sleep(2)
    subprocess.run([ADB, 'wait-for-device'], capture_output=True)

    if not a.skip_build:
        env = dict(os.environ, JAVA_HOME=os.path.join(tools, 'jdk17'), GRADLE_USER_HOME=os.path.join(tools, 'gradle-home'))
        gradlew = os.path.join(ROOT, 'android', 'gradlew.bat')
        subprocess.run([gradlew, ':app:assembleRelease', '-q'], cwd=os.path.join(ROOT, 'android'), env=env, check=True, shell=True)
    apk = os.path.join(ROOT, 'android', 'app', 'build', 'outputs', 'apk', 'release', 'app-release.apk')
    r = adb('install', '-r', apk)
    if b'Success' not in r:
        adb('uninstall', PKG)
        adb('install', apk, check=True)
    adb('shell', 'pm grant %s android.permission.READ_MEDIA_AUDIO' % PKG)

    try:
        if a.reseed or not os.path.exists(seed_path):
            seed(tools_cache, seed_path)
        else:
            ensure_songs(tools_cache)
        for loc in a.locales:
            for dev in a.devices:
                for attempt in range(2):
                    try:
                        run_profile(dev, loc, a.out, seed_path, tools_cache)
                        break
                    except RuntimeError as e:
                        log('  %s %s 失敗（第 %d 次）：%s' % (loc, dev, attempt + 1, e))
                        sh('pkill -f runner.sh')
                        if attempt == 1:
                            raise
    finally:
        sh('wm size reset; wm density reset')
        if not a.keep_emulator:
            stop_emulator()
    for p, s in OUT_SIZE_LOG:
        log(p, s)


if __name__ == '__main__':
    main()
